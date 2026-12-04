package com.amazoflow.sdk.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.json.JSONObject;

/**
 * Drains the outbox through a {@link SyncApi}: one flush at a time, per-item result handling,
 * backoff, batch halving on 400/413, and a pause on 401. Port of the Dart {@code SyncEngine} in
 * {@code sync_engine.dart}.
 *
 * <p>Blocking. Designed to run on the single sync thread. The accessors may be read from any thread.
 *
 * <p><b>Difference from Dart:</b> when a flush is requested while another is running, Dart returns the
 * running future and the caller can await it. Here the second caller sets the {@code again} flag and
 * returns immediately without waiting; the running flush loops again before it finishes, so the
 * requested work still happens, just not before the second call returns.
 */
public final class SyncEngine {

    /** Lower clamp of the batch size. */
    public static final int MIN_BATCH_SIZE = 1;

    /** Upper clamp of the batch size. */
    public static final int MAX_BATCH_SIZE = 500;

    /** Called at the start of every flush; sends {@code /devices} when needed. */
    public interface Registrar {
        /**
         * @return the registration result; a non-OK status is handled like a failed batch
         */
        SendResult register();
    }

    private final OutboxStore outbox;
    private final SyncApi api;
    private final Registrar registrar;
    private final Backoff backoff;
    private final Clock clock;
    private final AfLog log;
    private final TimerFactory timers;
    private final Runnable retryTrigger;

    /** Guards every mutable field below. Never held across a network call. */
    private final Object lock = new Object();

    private int batchSize;
    private boolean flushing;
    private boolean again;
    private Cancellable retryTimer;
    private Long nextAttemptAtMs;
    private Long lastBackoffMs;
    private boolean paused;
    private boolean disposed;

    /**
     * @param outbox the durable queue to drain
     * @param api the sync API (batch and registration calls)
     * @param batchSize initial batch size, clamped to 1..500
     * @param registrar called at the start of every flush; null to skip registration
     * @param backoff the retry policy; null means {@code new Backoff()}
     * @param clock source of the current time; null means the system clock
     * @param log debug logger; null means a disabled logger
     * @param timers schedules retry timers
     * @param retryTrigger run when a retry timer fires; the core posts it onto the sync thread
     */
    public SyncEngine(OutboxStore outbox, SyncApi api, int batchSize, Registrar registrar, Backoff backoff,
                      Clock clock, AfLog log, TimerFactory timers, Runnable retryTrigger) {
        this.outbox = outbox;
        this.api = api;
        this.batchSize = clampBatch(batchSize);
        this.registrar = registrar;
        this.backoff = backoff != null ? backoff : new Backoff();
        this.clock = clock != null ? clock : Clock.SYSTEM;
        this.log = log != null ? log : new AfLog(false);
        this.timers = timers;
        this.retryTrigger = retryTrigger;
    }

    /** Equivalent to {@code flush(false)}. */
    public void flush() {
        flush(false);
    }

    /**
     * Flushes the outbox. Explicit callers pass {@code force} to ignore backoff. Never throws.
     *
     * <p>Does nothing when disposed or paused. A non-forced flush inside backoff does nothing. When another
     * flush is running, this call sets the again flag and returns; see the class note.
     *
     * @param force whether to ignore the retry backoff
     */
    public void flush(boolean force) {
        synchronized (lock) {
            if (disposed || paused) {
                return;
            }
            if (!force && inBackoffLocked()) {
                return;
            }
            if (flushing) {
                again = true;
                return;
            }
            flushing = true;
        }
        while (true) {
            try {
                synchronized (lock) {
                    again = false;
                }
                drain();
            } catch (Throwable e) {
                // Dart catches everything here: log, then schedule a retry.
                log.d("flush failed: " + e);
                synchronized (lock) {
                    flushing = false;
                    scheduleRetryLocked(null);
                }
                return;
            }
            synchronized (lock) {
                // Checked and cleared under one lock so a concurrent request is never lost.
                if (!(again && !paused && !disposed && nextAttemptAtMs == null)) {
                    flushing = false;
                    return;
                }
            }
        }
    }

    /** Sends batches until the outbox is empty, a retry is needed, the engine pauses, or it is disposed. */
    private void drain() {
        if (registrar != null) {
            SendResult r = registrar.register();
            if (!handleFailure(r != null ? r : SendResult.of(SendStatus.RETRY))) {
                return;
            }
        }
        while (!isDisposed()) {
            int size = currentBatchSize();
            List<JSONObject> items = outbox.peek(size);
            if (items.isEmpty()) {
                synchronized (lock) {
                    backoff.reset();
                    clearRetryLocked();
                }
                return;
            }
            SendResult res = api.sendBatch(items);
            switch (res.status) {
                case OK: {
                    List<String> done = new ArrayList<String>();
                    Set<Integer> seen = new HashSet<Integer>();
                    int retained = 0;
                    for (ItemResult r : res.results) {
                        if (r.index < 0 || r.index >= items.size()) {
                            continue;
                        }
                        seen.add(r.index);
                        if (r.status == ItemStatus.RETRY) {
                            retained++;
                        } else {
                            JSONObject item = items.get(r.index);
                            done.add(String.valueOf(item.opt("messageId")));
                            if (r.status == ItemStatus.REJECTED) {
                                log.d("item rejected: " + item.opt("kind") + " " + (r.code != null ? r.code : ""));
                            }
                        }
                    }
                    // Items the server did not mention are kept, as in Dart.
                    retained += items.size() - seen.size();
                    outbox.remove(done);
                    if (retained > 0) {
                        synchronized (lock) {
                            scheduleRetryLocked(null);
                        }
                        return;
                    }
                    synchronized (lock) {
                        backoff.reset();
                        clearRetryLocked();
                    }
                    if (items.size() < currentBatchSize()) {
                        return;
                    }
                    break;
                }
                case UNAUTHORIZED:
                    synchronized (lock) {
                        paused = true;
                    }
                    log.d("401 from the server: publishable key is invalid or revoked; "
                            + "the SDK is paused until the app restarts");
                    return;
                case TOO_LARGE:
                case BAD_REQUEST:
                    if (size > 1) {
                        int next = clampBatch(size / 2);
                        synchronized (lock) {
                            batchSize = next;
                        }
                        log.d("batch refused (" + res.httpStatus + "); batch size now " + next);
                    } else {
                        log.d("dropping item refused with " + res.httpStatus + ": " + items.get(0).opt("kind"));
                        outbox.remove(Collections.singletonList(String.valueOf(items.get(0).opt("messageId"))));
                    }
                    break;
                case RETRY:
                    synchronized (lock) {
                        scheduleRetryLocked(res.retryAfterMs);
                    }
                    return;
                default:
                    return;
            }
        }
    }

    /** Returns true when the flush may continue (Dart {@code _handleFailure}). */
    private boolean handleFailure(SendResult r) {
        switch (r.status) {
            case OK:
            case BAD_REQUEST:
                return true;
            case UNAUTHORIZED:
                synchronized (lock) {
                    paused = true;
                }
                log.d("401 from the server: publishable key is invalid or revoked");
                return false;
            case TOO_LARGE:
            case RETRY:
                synchronized (lock) {
                    scheduleRetryLocked(r.retryAfterMs);
                }
                return false;
            default:
                return false;
        }
    }

    /** Must hold {@link #lock}. */
    private void scheduleRetryLocked(Long retryAfterMs) {
        if (disposed) {
            return;
        }
        long d = backoff.nextMillis(retryAfterMs);
        lastBackoffMs = d;
        nextAttemptAtMs = clock.nowMillis() + d;
        if (retryTimer != null) {
            retryTimer.cancel();
        }
        if (timers != null) {
            retryTimer = timers.schedule(d, new Runnable() {
                @Override
                public void run() {
                    synchronized (lock) {
                        retryTimer = null;
                    }
                    if (retryTrigger != null) {
                        retryTrigger.run();
                    }
                }
            });
        }
        log.d("will retry in " + d + " ms");
    }

    /** Must hold {@link #lock}. */
    private void clearRetryLocked() {
        if (retryTimer != null) {
            retryTimer.cancel();
        }
        retryTimer = null;
        nextAttemptAtMs = null;
    }

    /** Must hold {@link #lock}. */
    private boolean inBackoffLocked() {
        return nextAttemptAtMs != null && clock.nowMillis() < nextAttemptAtMs.longValue();
    }

    private static int clampBatch(int n) {
        return Math.max(MIN_BATCH_SIZE, Math.min(MAX_BATCH_SIZE, n));
    }

    private boolean isDisposed() {
        synchronized (lock) {
            return disposed;
        }
    }

    /** True after a 401. Nothing is sent until the app restarts. */
    public boolean isPaused() {
        synchronized (lock) {
            return paused;
        }
    }

    /** The current batch size, after any halving. */
    public int currentBatchSize() {
        synchronized (lock) {
            return batchSize;
        }
    }

    /**
     * @return when a retry is due, in epoch milliseconds, or null
     */
    public Long nextAttemptAtMillis() {
        synchronized (lock) {
            return nextAttemptAtMs;
        }
    }

    /** True while a retry is pending and the clock is before its due time. */
    public boolean isInBackoff() {
        synchronized (lock) {
            return inBackoffLocked();
        }
    }

    /**
     * @return the most recent backoff delay in milliseconds, or null when none was scheduled
     */
    public Long lastBackoffMillis() {
        synchronized (lock) {
            return lastBackoffMs;
        }
    }

    /** Stops the engine: no further flush does anything and the pending retry timer is cancelled. */
    public void dispose() {
        synchronized (lock) {
            disposed = true;
            if (retryTimer != null) {
                retryTimer.cancel();
            }
        }
    }
}
