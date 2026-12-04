package com.amazoflow.sdk;

import com.amazoflow.sdk.core.AmazoflowCore;
import com.amazoflow.sdk.core.AmazoflowRuntime;
import com.amazoflow.sdk.core.NotificationOpen;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * Hands notification opens to host code on the main thread. The core delivers opens on its own thread;
 * every host listener and {@code getInitialOpen} callback is posted to {@code main} instead.
 *
 * <p>Package-private and free of Android types, so the JVM tests drive it with a direct executor.
 */
final class NotificationDispatcher {

    /** The runtime operations the dispatcher needs. */
    interface Source {
        void addOpenedListener(AmazoflowCore.OpenListener listener);

        void removeOpenedListener(AmazoflowCore.OpenListener listener);

        void getInitialOpen(AmazoflowRuntime.Callback<NotificationOpen> callback);
    }

    /** Adapts a runtime to {@link Source}. */
    static Source sourceOf(final AmazoflowRuntime runtime) {
        return new Source() {
            @Override
            public void addOpenedListener(AmazoflowCore.OpenListener listener) {
                runtime.addOpenedListener(listener);
            }

            @Override
            public void removeOpenedListener(AmazoflowCore.OpenListener listener) {
                runtime.removeOpenedListener(listener);
            }

            @Override
            public void getInitialOpen(AmazoflowRuntime.Callback<NotificationOpen> callback) {
                runtime.getInitialOpen(callback);
            }
        };
    }

    private final Source source;
    private final Executor main;
    /** One relay per host listener, so adding the same listener twice registers it once. Guarded by this. */
    private final Map<AmazoflowCore.OpenListener, Relay> relays = new HashMap<AmazoflowCore.OpenListener, Relay>();

    NotificationDispatcher(Source source, Executor main) {
        this.source = source;
        this.main = main;
    }

    /**
     * Registers a host listener. Adding a listener already registered does nothing.
     *
     * @param listener the listener; null is ignored
     */
    synchronized void add(AmazoflowCore.OpenListener listener) {
        if (listener == null || relays.containsKey(listener)) {
            return;
        }
        Relay relay = new Relay(listener, main);
        relays.put(listener, relay);
        source.addOpenedListener(relay);
    }

    /**
     * Unregisters a host listener. Once this returns, the listener is not called again, even for an open that
     * was already posted to the main thread.
     *
     * @param listener the listener; null or unknown listeners are ignored
     */
    synchronized void remove(AmazoflowCore.OpenListener listener) {
        if (listener == null) {
            return;
        }
        Relay relay = relays.remove(listener);
        if (relay == null) {
            return;
        }
        relay.active = false;
        source.removeOpenedListener(relay);
    }

    /**
     * Asks for the launch open. The callback runs on the main thread.
     *
     * @param callback receives the open, or null; null callbacks are ignored
     */
    void getInitialOpen(final AmazoflowRuntime.Callback<NotificationOpen> callback) {
        if (callback == null) {
            return;
        }
        source.getInitialOpen(new AmazoflowRuntime.Callback<NotificationOpen>() {
            @Override
            public void onResult(final NotificationOpen value) {
                main.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            callback.onResult(value);
                        } catch (Throwable ignored) {
                            // A host callback failure must not escape the SDK; the runtime does the same.
                        }
                    }
                });
            }
        });
    }

    /** Receives opens on the core thread and posts the host call to the main thread. */
    private static final class Relay implements AmazoflowCore.OpenListener {
        private final AmazoflowCore.OpenListener listener;
        private final Executor main;
        /** False once removed; checked on the main thread just before the call. */
        volatile boolean active = true;

        Relay(AmazoflowCore.OpenListener listener, Executor main) {
            this.listener = listener;
            this.main = main;
        }

        @Override
        public void onOpened(final NotificationOpen open) {
            try {
                main.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (!active) {
                            return;
                        }
                        try {
                            listener.onOpened(open);
                        } catch (Throwable ignored) {
                            // A host listener failure must not stop the other listeners.
                        }
                    }
                });
            } catch (Throwable ignored) {
                // A rejected post drops this delivery only.
            }
        }
    }
}
