package com.amazoflow.sdk.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Production {@link PendingEventSource} over a {@link PendingStore}. Drains the native queue
 * and returns the raw events, oldest first. Entries that are not JSON objects are skipped.
 * Never throws: an unavailable store gives an empty list.
 */
public final class NativePendingEventSource implements PendingEventSource {
    private final PendingStore store;

    /**
     * @param store the pending store to drain
     */
    public NativePendingEventSource(PendingStore store) {
        this.store = store;
    }

    /**
     * Returns and clears the pending events.
     *
     * @return the raw events, oldest first; empty when the store is unavailable
     */
    @Override
    public List<JSONObject> drainPendingEvents() {
        List<JSONObject> out = new ArrayList<JSONObject>();
        try {
            JSONArray drained = store.drain();
            for (int i = 0; i < drained.length(); i++) {
                Object item = drained.opt(i);
                if (item instanceof JSONObject) {
                    out.add((JSONObject) item);
                }
            }
        } catch (RuntimeException e) {
            // Mirror the Dart source: a failing store is an empty drain, never an exception.
            return new ArrayList<JSONObject>();
        }
        return out;
    }
}
