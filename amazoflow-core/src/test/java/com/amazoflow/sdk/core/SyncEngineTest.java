package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Port of test/sync_client_test.dart, group "SyncEngine". */
class SyncEngineTest {

    /** Clock the test moves by hand. */
    static final class FakeClock implements Clock {
        long now = 1796212800000L; // 2026-12-02T12:00:00.000Z

        @Override
        public long nowMillis() {
            return now;
        }
    }

    /** Timers that never fire on their own; the test records delays and fires by hand. */
    static final class FakeTimers implements TimerFactory {
        final List<Long> delays = new ArrayList<Long>();
        final List<Runnable> pending = new ArrayList<Runnable>();

        @Override
        public Cancellable schedule(long delayMs, final Runnable fire) {
            delays.add(delayMs);
            final Runnable task = fire;
            pending.add(task);
            return new Cancellable() {
                @Override
                public void cancel() {
                    pending.remove(task);
                }
            };
        }
    }

    private MemoryOutboxStore outbox;
    private FakeClock clock;
    private FakeTimers timers;
    private FakeTransport server;
    private int retriggers;
    private SyncEngine engine;

    @BeforeEach
    void setUp() {
        outbox = new MemoryOutboxStore();
        clock = new FakeClock();
        timers = new FakeTimers();
        server = new FakeTransport();
        retriggers = 0;
        engine = null;
    }

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.dispose();
        }
    }

    private SyncEngine engineFor(int batchSize, SyncEngine.Registrar reg) {
        SyncClient client = SyncClientTest.clientFor(server, true);
        engine = new SyncEngine(outbox, client, batchSize, reg,
                new Backoff(new Random(3), 1000L, 600000L), clock, new AfLog(false), timers,
                new Runnable() {
                    @Override
                    public void run() {
                        retriggers++;
                    }
                });
        return engine;
    }

    private SyncEngine engineFor(int batchSize) {
        return engineFor(batchSize, null);
    }

    private void seed(int n) {
        for (int i = 0; i < n; i++) {
            outbox.add(OutboxTest.eventItem(String.format("msg%05d", i)));
        }
    }

    private List<String> queuedIds() {
        List<String> out = new ArrayList<String>();
        for (JSONObject o : outbox.peek(10)) {
            out.add(o.optString("messageId"));
        }
        return out;
    }

    private static JSONObject resultRow(int i, String status) {
        return new JSONObject().put("i", i).put("status", status);
    }

    private static JSONObject resultRow(int i, String status, String code) {
        return new JSONObject().put("i", i).put("status", status).put("code", code);
    }

    private static HttpResult resultsBody(JSONObject... rows) {
        JSONArray arr = new JSONArray();
        for (JSONObject row : rows) {
            arr.put(row);
        }
        return FakeTransport.jsonResponse(new JSONObject().put("results", arr), 200, FakeTransport.noHeaders());
    }

    @Test
    void okDuplicateAndRejectedItemsAreDeletedRetryItemsStay() {
        seed(4);
        server.setResponder((r, i) -> resultsBody(
                resultRow(0, "ok"),
                resultRow(1, "duplicate"),
                resultRow(2, "rejected", "invalid"),
                resultRow(3, "retry")));
        SyncEngine e = engineFor(50);
        e.flush(false);
        assertEquals(Arrays.asList("msg00003"), queuedIds());
        assertEquals(1, timers.delays.size()); // a retry was scheduled
    }

    @Test
    void sendsInBatchSizeChunksUntilEmpty() {
        seed(5);
        SyncEngine e = engineFor(2);
        e.flush(false);
        List<Integer> sizes = new ArrayList<Integer>();
        try {
            for (FakeTransport.Recorded b : server.batches()) {
                sizes.add(b.items().size());
            }
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        assertEquals(Arrays.asList(2, 2, 1), sizes);
        assertEquals(0, outbox.count());
    }

    @Test
    void fiveXxKeepsItemsAndBacksOffLaterSuccessClearsTheBackoff() {
        seed(2);
        boolean[] fail = {true};
        server.setResponder((r, i) -> fail[0]
                ? FakeTransport.textResponse("boom", 503)
                : FakeTransport.defaultResponder(r, i));
        SyncEngine e = engineFor(50);
        e.flush(false);
        assertEquals(2, outbox.count());
        assertTrue(e.isInBackoff());
        long last = e.lastBackoffMillis();
        assertTrue(last >= 500L && last <= 1000L, "backoff " + last);
        // Non-forced flushes respect the backoff.
        e.flush(false);
        assertEquals(1, server.batches().size());
        fail[0] = false;
        e.flush(true);
        assertEquals(0, outbox.count());
        assertFalse(e.isInBackoff());
    }

    @Test
    void retryAfterOf429IsHonoured() {
        seed(1);
        server.setResponder((r, i) -> FakeTransport.jsonResponse(
                new JSONObject().put("error", "slow"), 429, FakeTransport.header("retry-after", "120")));
        SyncEngine e = engineFor(50);
        e.flush(false);
        assertEquals(Long.valueOf(120000L), e.lastBackoffMillis());
        assertEquals(1, outbox.count());
    }

    @Test
    void unauthorizedPausesTheEngineAndKeepsItems() {
        seed(2);
        server.setResponder((r, i) -> FakeTransport.jsonResponse(
                new JSONObject().put("error", "bad key"), 401, FakeTransport.noHeaders()));
        SyncEngine e = engineFor(50);
        e.flush(false);
        assertTrue(e.isPaused());
        e.flush(true);
        assertEquals(1, server.batches().size()); // nothing more is sent
        assertEquals(2, outbox.count());
    }

    @Test
    void payloadTooLargeHalvesTheBatchAndASingleRefusedItemIsDropped() {
        seed(3);
        server.setResponder((r, i) -> {
            if (r.items().size() > 1) {
                return FakeTransport.jsonResponse(new JSONObject().put("error", "big"), 413,
                        FakeTransport.noHeaders());
            }
            return FakeTransport.defaultResponder(r, i);
        });
        SyncEngine e = engineFor(50);
        e.flush(false);
        assertEquals(1, e.currentBatchSize());
        assertEquals(0, outbox.count());
    }

    @Test
    void badRequestIsolatesTheBadItemBySplitting() {
        seed(4);
        server.setResponder((r, i) -> {
            for (JSONObject item : r.items()) {
                if ("msg00002".equals(item.optString("messageId"))) {
                    return FakeTransport.jsonResponse(new JSONObject().put("error", "bad"), 400,
                            FakeTransport.noHeaders());
                }
            }
            return FakeTransport.defaultResponder(r, i);
        });
        SyncEngine e = engineFor(50);
        e.flush(false);
        assertEquals(0, outbox.count()); // good items sent, bad one dropped
    }

    @Test
    void onlyOneFlushRunsAtATime() throws InterruptedException {
        seed(1);
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        server.setResponder((r, i) -> {
            entered.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IOException("release never came");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException(ex);
            }
            return FakeTransport.defaultResponder(r, i);
        });
        final SyncEngine e = engineFor(50);

        Thread first = new Thread(new Runnable() {
            @Override
            public void run() {
                e.flush(false);
            }
        });
        first.start();
        assertTrue(entered.await(10, TimeUnit.SECONDS), "first flush never reached the server");

        // While the first flush is blocked in the network call, two more requests arrive. Neither waits
        // for the running flush (see the SyncEngine class note); both must return promptly.
        Thread second = new Thread(new Runnable() {
            @Override
            public void run() {
                e.flush(false);
            }
        });
        Thread third = new Thread(new Runnable() {
            @Override
            public void run() {
                e.flush(false);
            }
        });
        second.start();
        third.start();
        second.join(10000);
        third.join(10000);
        assertFalse(second.isAlive(), "second flush must not wait for the running one");
        assertFalse(third.isAlive(), "third flush must not wait for the running one");

        release.countDown();
        first.join(10000);
        assertFalse(first.isAlive());
        assertEquals(1, server.batches().size());
        assertEquals(0, outbox.count());
    }

    @Test
    void registrationHappensBeforeTheFirstBatchAndFailureBlocksIt() {
        seed(1);
        final boolean[] registered = {false};
        SyncEngine e = engineFor(50, new SyncEngine.Registrar() {
            @Override
            public SendResult register() {
                registered[0] = true;
                return SendResult.of(SendStatus.RETRY);
            }
        });
        e.flush(false);
        assertTrue(registered[0]);
        assertTrue(server.batches().isEmpty());
        assertEquals(1, outbox.count());
    }

    @Test
    void itemsMissingFromTheResultsAreKept() {
        seed(2);
        server.setResponder((r, i) -> resultsBody(resultRow(0, "ok")));
        SyncEngine e = engineFor(50);
        e.flush(false);
        assertEquals(1, outbox.count());
    }

    @Test
    void retriggerIsNotCalledByAFlushItself() {
        // Extra: the retry trigger only runs when a retry timer fires, never from a plain flush.
        seed(1);
        server.setResponder((r, i) -> FakeTransport.textResponse("boom", 503));
        SyncEngine e = engineFor(50);
        e.flush(false);
        assertEquals(0, retriggers);
        assertNotNull(e.nextAttemptAtMillis());
        // Firing the timer runs the trigger; the trigger is wired to the core's sync thread in production.
        timers.pending.get(0).run();
        assertEquals(1, retriggers);
    }
}
