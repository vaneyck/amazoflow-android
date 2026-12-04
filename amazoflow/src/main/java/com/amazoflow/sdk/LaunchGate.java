package com.amazoflow.sdk;

/**
 * Decides when the SDK core starts on a cold launch, so the launch notification is captured first.
 *
 * <p>When {@code Amazoflow.initialize} runs in {@code Application.onCreate}, the core's start drain could finish
 * before the launch activity's intent is captured. This gate holds the start until the first activity has been
 * created and its intent captured, or until {@link #TIMEOUT_MS} has passed, whichever comes first. When the
 * start is requested from an Activity context, or an activity has already been seen, the gate starts at once.
 *
 * <p>The action runs at most once. A first activity that arrives after the timeout does not run it again.
 * Package-private and free of Android types: the production {@link MainThread} wraps a {@code Handler}, and the
 * JVM tests drive it with a fake.
 */
final class LaunchGate {

    /** How long a cold start waits for the first activity before starting the core anyway. */
    static final long TIMEOUT_MS = 1500L;

    /** The main-thread operations the gate needs. */
    interface MainThread {
        /** Runs {@code r} after {@code delayMs}. */
        void postDelayed(Runnable r, long delayMs);

        /** Cancels a delayed {@code r} that has not run yet. */
        void remove(Runnable r);
    }

    private final MainThread main;
    private final Runnable action;
    private final Runnable timeout = new Runnable() {
        @Override
        public void run() {
            fire();
        }
    };

    /** Set once {@link #start} has run. Guarded by this. */
    private boolean started;
    /** Set once any activity has been created and its intent captured. Guarded by this. */
    private boolean activitySeen;
    /** Set once the action has been claimed. Guarded by this. */
    private boolean fired;

    /**
     * @param main   the main-thread scheduler
     * @param action starts the core; runs at most once
     */
    LaunchGate(MainThread main, Runnable action) {
        this.main = main;
        this.action = action;
    }

    /**
     * Starts the gate. Call it once, on the main thread.
     *
     * @param applicationContext true when initialize was called with the Application context
     */
    void start(boolean applicationContext) {
        boolean now;
        synchronized (this) {
            if (started) {
                return;
            }
            started = true;
            now = !applicationContext || activitySeen;
        }
        if (now) {
            fire();
        } else {
            main.postDelayed(timeout, TIMEOUT_MS);
        }
    }

    /**
     * Call after the first activity's intent has been captured. Later calls do nothing.
     */
    void onActivityCreated() {
        synchronized (this) {
            activitySeen = true;
            if (!started) {
                return;
            }
        }
        fire();
    }

    /** Runs the action once and cancels the timeout. */
    private void fire() {
        synchronized (this) {
            if (fired) {
                return;
            }
            fired = true;
        }
        main.remove(timeout);
        try {
            action.run();
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }
}
