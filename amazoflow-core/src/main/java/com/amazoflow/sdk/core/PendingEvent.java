package com.amazoflow.sdk.core;

import org.json.JSONObject;

/**
 * A native pending event after normalization. Port of the Dart {@code PendingNotificationEvent}.
 * {@link #type} is {@code opened}, {@code action_tapped} or {@code dismissed}.
 */
public final class PendingEvent {
    /** Notification id (`n_...`). */
    public final String nid;
    /** {@code opened}, {@code action_tapped} or {@code dismissed}. */
    public final String type;
    /** Event time, epoch milliseconds, UTC. */
    public final long atMillis;
    /** Action identifier for {@code action_tapped}; null otherwise. */
    public final String actionId;
    /** Deep link as received, or null. */
    public final String deepLink;
    /** Opaque metadata object, or null. */
    public final JSONObject metadata;

    /**
     * @param nid notification id
     * @param type {@code opened}, {@code action_tapped} or {@code dismissed}
     * @param atMillis event time, epoch milliseconds
     * @param actionId action identifier for {@code action_tapped}, else null
     * @param deepLink deep link, else null
     * @param metadata opaque metadata, else null
     */
    public PendingEvent(String nid, String type, long atMillis, String actionId,
                        String deepLink, JSONObject metadata) {
        this.nid = nid;
        this.type = type;
        this.atMillis = atMillis;
        this.actionId = actionId;
        this.deepLink = deepLink;
        this.metadata = metadata;
    }

    /**
     * True for events the host sees as opens ({@code opened} and {@code action_tapped}).
     * A dismissal only produces a receipt.
     *
     * @return whether this event is an open
     */
    public boolean isOpen() {
        return "opened".equals(type) || "action_tapped".equals(type);
    }

    /**
     * Converts this event to the open the host sees. Only meaningful when {@link #isOpen()}.
     *
     * @return the open with the same fields
     */
    public NotificationOpen toOpen() {
        return new NotificationOpen(nid, type, atMillis, actionId, deepLink, metadata);
    }
}
