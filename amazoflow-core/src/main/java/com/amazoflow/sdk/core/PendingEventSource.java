package com.amazoflow.sdk.core;

import java.util.List;

import org.json.JSONObject;

/** The native pending notification events. */
public interface PendingEventSource {
    /** Returns the pending events, oldest first, and clears them. Never throws. */
    List<JSONObject> drainPendingEvents();
}
