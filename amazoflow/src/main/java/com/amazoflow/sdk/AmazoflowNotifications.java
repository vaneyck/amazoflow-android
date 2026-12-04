package com.amazoflow.sdk;

import com.amazoflow.sdk.core.AmazoflowCore;
import com.amazoflow.sdk.core.AmazoflowRuntime;
import com.amazoflow.sdk.core.NotificationOpen;

/**
 * Notification opens. Listeners and {@link #getInitialOpen} callbacks run on the main thread. Works without
 * an Activity, so a headless host (such as the Flutter bridge) can use it.
 */
public final class AmazoflowNotifications {

    private final NotificationDispatcher dispatcher;

    AmazoflowNotifications(NotificationDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    /**
     * Registers a listener for every notification open, including the launch open. Adding the same listener twice
     * registers it once.
     *
     * @param listener the listener; null is ignored
     */
    public void addOnOpenedListener(AmazoflowCore.OpenListener listener) {
        try {
            dispatcher.add(listener);
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /**
     * Unregisters a listener. It is not called again once this returns.
     *
     * @param listener a listener previously added; others are ignored
     */
    public void removeOnOpenedListener(AmazoflowCore.OpenListener listener) {
        try {
            dispatcher.remove(listener);
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /**
     * The notification that launched the app, handed out once. The callback receives the open, or null when no
     * notification launched the app. It waits until the SDK has started, so it may be called before
     * {@code Amazoflow.initialize}.
     *
     * @param callback receives the open on the main thread; null is ignored
     */
    public void getInitialOpen(AmazoflowRuntime.Callback<NotificationOpen> callback) {
        try {
            dispatcher.getInitialOpen(callback);
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }
}
