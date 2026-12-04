package com.amazoflow.sdk.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Holds the SDK instance and the pre-initialize call queue. Port of the Dart {@code AmazoflowRuntime} in
 * {@code runtime.dart}, without the Flutter lifecycle and path-provider parts (platform glue comes later).
 *
 * <p>Calls made before {@link #initialize} are queued (up to {@value #MAX_PENDING_CALLS}), each with the time of
 * its call, and replayed in order on the core thread once the core has started. Calls are never lost to a race:
 * the queue is drained under the same lock that publishes the core, so every later call is posted after the
 * replay.
 *
 * <p><b>Callback threads.</b> {@link Callback}s from {@link #getInitialOpen} run on the core thread when the
 * launch completes, or on the calling thread when the answer is already known. {@code flush} callbacks run on
 * the sync thread.
 *
 * <p>Every public method is safe to call at any time and never throws.
 */
public final class AmazoflowRuntime {

    /** Maximum number of calls queued before {@link #initialize}. Further calls are dropped. */
    public static final int MAX_PENDING_CALLS = 1000;

    /** Builds the core for {@link #initialize}. Production wires storage, transport and platform sources. */
    public interface CoreFactory {
        /**
         * @param publishableKey the publishable key
         * @param options        the options
         * @return a core, not yet started
         * @throws Exception when the core cannot be built; the call queue is kept for a later initialize
         */
        AmazoflowCore create(String publishableKey, AmazoflowOptions options) throws Exception;
    }

    /** Receives a result. */
    public interface Callback<T> {
        /** @param value the result, or null */
        void onResult(T value);
    }

    /** One call, run against the core with the time it was made. */
    private interface CoreCall {
        void apply(AmazoflowCore core, long atMillis);
    }

    private static final class Pending {
        final CoreCall action;
        final long atMillis;
        final Runnable onDrop;

        Pending(CoreCall action, long atMillis, Runnable onDrop) {
            this.action = action;
            this.atMillis = atMillis;
            this.onDrop = onDrop;
        }
    }

    private final Clock clock;
    /** Guards every field below. Never held while a callback or listener runs. */
    private final Object lock = new Object();
    private final List<Pending> pending = new ArrayList<Pending>();
    private final List<Callback<NotificationOpen>> waiting = new ArrayList<Callback<NotificationOpen>>();
    private final CopyOnWriteArrayList<AmazoflowCore.OpenListener> listeners =
            new CopyOnWriteArrayList<AmazoflowCore.OpenListener>();
    private final AmazoflowCore.OpenListener broadcast = new AmazoflowCore.OpenListener() {
        @Override
        public void onOpened(NotificationOpen open) {
            for (AmazoflowCore.OpenListener l : listeners) {
                try {
                    l.onOpened(open);
                } catch (Throwable e) {
                    log.d("open listener failed: " + e);
                }
            }
        }
    };

    private AmazoflowCore core;
    private boolean initializing;
    private boolean disabled;
    private boolean launchDone;
    private NotificationOpen initialOpen;
    private boolean initialOpenTaken;
    private volatile AfLog log = new AfLog(false);

    /** Creates a runtime with the system clock. */
    public AmazoflowRuntime() {
        this(Clock.SYSTEM);
    }

    /**
     * @param clock source of the time stamped on queued calls
     */
    public AmazoflowRuntime(Clock clock) {
        this.clock = clock;
    }

    /**
     * Starts the SDK. A second call is ignored. With {@code options.enabled} false the SDK does nothing: queued
     * calls are dropped and later calls are ignored. A failing factory or start keeps the queue for a later call
     * to {@code initialize}.
     *
     * @param publishableKey the publishable key
     * @param options        the options; null means the defaults
     * @param factory        builds the core
     */
    public void initialize(String publishableKey, AmazoflowOptions options, CoreFactory factory) {
        try {
            AmazoflowOptions opts = options != null ? options : new AmazoflowOptions.Builder().build();
            log = new AfLog(opts.debugLogging);
            if (!opts.enabled) {
                List<Pending> dropped;
                synchronized (lock) {
                    if (core != null || initializing) {
                        log.d("initialize called twice; ignoring");
                        return;
                    }
                    disabled = true;
                    dropped = takePendingLocked();
                }
                completeLaunch(null);
                runDrops(dropped);
                return;
            }
            synchronized (lock) {
                if (core != null || initializing) {
                    log.d("initialize called twice; ignoring");
                    return;
                }
                initializing = true;
            }

            final AmazoflowCore created;
            try {
                created = factory.create(publishableKey, opts);
            } catch (Throwable e) {
                log.d("initialize failed: " + e);
                failInitialize(null);
                return;
            }
            if (created == null) {
                log.d("initialize failed: the factory returned no core");
                failInitialize(null);
                return;
            }
            // Subscribe before start(): the start drain emits opens.
            created.addOpenedListener(broadcast);
            created.start(() -> onStarted(created));
        } catch (Throwable e) {
            log.d("initialize failed: " + e);
            failInitialize(null);
        }
    }

    private void failInitialize(NotificationOpen open) {
        synchronized (lock) {
            initializing = false;
        }
        completeLaunch(open);
    }

    /** Runs on the core thread once the core has started (or failed to). */
    private void onStarted(AmazoflowCore created) {
        boolean ok = created.isStarted();
        NotificationOpen open = ok ? created.launchOpen() : null;
        synchronized (lock) {
            initializing = false;
            if (ok) {
                core = created;
                for (Pending p : takePendingLocked()) {
                    try {
                        p.action.apply(created, p.atMillis);
                    } catch (Throwable e) {
                        log.d("queued call failed: " + e);
                    }
                }
            }
        }
        if (!ok) {
            log.d("initialize failed: the core did not start");
            created.dispose();
        }
        completeLaunch(open);
    }

    /** Marks the launch finished and answers the waiting {@link #getInitialOpen} callbacks. */
    private void completeLaunch(NotificationOpen open) {
        List<Callback<NotificationOpen>> ready;
        synchronized (lock) {
            launchDone = true;
            initialOpen = open;
            initialOpenTaken = false;
            ready = new ArrayList<Callback<NotificationOpen>>(waiting);
            waiting.clear();
        }
        for (Callback<NotificationOpen> cb : ready) {
            deliverInitialOpen(cb);
        }
    }

    /**
     * The launch open, handed out once: the first caller gets it, later callers get null. Waits for the start
     * drain, so a call made before {@link #initialize} completes is answered after it. Answers null when the SDK
     * is disabled or no notification launched the app. Waits forever if initialize is never called.
     *
     * @param callback receives the open, or null
     */
    public void getInitialOpen(Callback<NotificationOpen> callback) {
        if (callback == null) {
            return;
        }
        boolean ready;
        synchronized (lock) {
            ready = launchDone;
            if (!ready) {
                waiting.add(callback);
            }
        }
        if (ready) {
            deliverInitialOpen(callback);
        }
    }

    private void deliverInitialOpen(Callback<NotificationOpen> cb) {
        NotificationOpen value;
        synchronized (lock) {
            if (initialOpenTaken) {
                value = null;
            } else {
                initialOpenTaken = true;
                value = initialOpen;
            }
        }
        try {
            cb.onResult(value);
        } catch (Throwable e) {
            log.d("initial open callback failed: " + e);
        }
    }

    /**
     * Registers a listener for opens. Works before {@link #initialize}; the listener receives every open after
     * its receipt is queued, including the launch open.
     *
     * @param listener the listener; null is ignored
     */
    public void addOpenedListener(AmazoflowCore.OpenListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    /** @param listener a listener previously added */
    public void removeOpenedListener(AmazoflowCore.OpenListener listener) {
        listeners.remove(listener);
    }

    /**
     * Records an identify. Queued until the core is ready.
     *
     * @param userId the user id
     * @param traits traits, or null
     */
    public void identify(final String userId, final Map<String, ?> traits) {
        call((c, at) -> c.identify(userId, traits, at), null);
    }

    /** Clears the user. Queued until the core is ready. */
    public void reset() {
        call((c, at) -> c.reset(at), null);
    }

    /**
     * Records a track event. Queued until the core is ready.
     *
     * @param name       the event name
     * @param properties the properties, or null
     */
    public void track(final String name, final Map<String, ?> properties) {
        call((c, at) -> c.track(name, properties, at), null);
    }

    /**
     * Records user properties. Queued until the core is ready.
     *
     * @param properties the properties
     */
    public void setUserProperties(final Map<String, ?> properties) {
        call((c, at) -> c.setUserProperties(properties, at), null);
    }

    /**
     * Sets or clears the push token. Queued until the core is ready.
     *
     * @param token the token, or null to clear it
     */
    public void setPushToken(final String token) {
        call((c, at) -> c.setPushToken(token), null);
    }

    /**
     * Records a screen view. Queued until the core is ready.
     *
     * @param route the route
     */
    public void screenView(final String route) {
        call((c, at) -> c.screenView(route, at), null);
    }

    /**
     * Forces a flush. Queued until the core is ready.
     *
     * @param onDone run on the sync thread after the flush, or at once when the call is dropped; may be null
     */
    public void flush(final Runnable onDone) {
        call((c, at) -> c.flush(onDone), onDone);
    }

    /**
     * Tells the core the app returned to the foreground. Does nothing before the core is ready (not queued).
     */
    public void appDidEnterForeground() {
        AmazoflowCore c = currentCore();
        if (c != null) {
            c.onForeground();
        }
    }

    /**
     * Tells the core the app went to the background. Does nothing before the core is ready (not queued).
     */
    public void appDidEnterBackground() {
        AmazoflowCore c = currentCore();
        if (c != null) {
            c.onBackground();
        }
    }

    /** @return the installation id, or null before the core is ready */
    public String installationId() {
        AmazoflowCore c = currentCore();
        return c == null ? null : c.installationId();
    }

    /** Stops the core: timers stop and no further events are sent. */
    public void shutdown() {
        AmazoflowCore c = currentCore();
        if (c != null) {
            c.dispose();
        }
    }

    /**
     * Runs {@code action} now, or queues it until the core is ready. The time is taken at call time.
     *
     * <p>The call is made under the lock so that a queued call and a later call keep their order.
     */
    private void call(CoreCall action, Runnable onDrop) {
        try {
            long at = clock.nowMillis();
            Runnable drop = null;
            synchronized (lock) {
                if (core != null) {
                    action.apply(core, at);
                    return;
                }
                if (disabled || pending.size() >= MAX_PENDING_CALLS) {
                    drop = onDrop;
                } else {
                    pending.add(new Pending(action, at, onDrop));
                    return;
                }
            }
            if (drop != null) {
                drop.run();
            }
        } catch (Throwable e) {
            log.d("call failed: " + e);
        }
    }

    private AmazoflowCore currentCore() {
        synchronized (lock) {
            return core;
        }
    }

    /** Must hold {@link #lock}. */
    private List<Pending> takePendingLocked() {
        List<Pending> taken = new ArrayList<Pending>(pending);
        pending.clear();
        return taken;
    }

    private void runDrops(List<Pending> dropped) {
        for (Pending p : dropped) {
            if (p.onDrop != null) {
                try {
                    p.onDrop.run();
                } catch (Throwable e) {
                    log.d("dropped callback failed: " + e);
                }
            }
        }
    }

}
