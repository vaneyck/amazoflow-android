package com.amazoflow.sdk.core;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Native pending-events queue over a {@link KeyValueStore}. It survives process death, so an
 * {@code opened} event captured before the host runs is kept until it is drained.
 *
 * <p>Ported from the Flutter plugin's SharedPreferences store; the on-disk key and queue
 * format are unchanged. Both methods are serialised on this instance.
 */
public final class PendingStore {
    private final KeyValueStore kv;

    /**
     * @param kv the key-value store that holds the queue; writes must be synchronous
     */
    public PendingStore(KeyValueStore kv) {
        this.kv = kv;
    }

    /**
     * Appends an event. The write is synchronous: the value is persisted when this returns.
     * A null event is ignored.
     *
     * @param event the pending event to append
     */
    public synchronized void add(JSONObject event) {
        if (event == null) {
            return;
        }
        String current = kv.getString(AfPayload.PENDING_KEY);
        String next = AfPayload.appendPending(current, event);
        kv.putString(AfPayload.PENDING_KEY, next);
    }

    /**
     * Returns every pending event, oldest first, and removes them, so an event is handed out
     * once. A corrupt queue is dropped as well (it parses to an empty array).
     *
     * @return the drained events, never null
     */
    public synchronized JSONArray drain() {
        String current = kv.getString(AfPayload.PENDING_KEY);
        kv.remove(AfPayload.PENDING_KEY);
        return AfPayload.parsePendingQueue(current);
    }
}
