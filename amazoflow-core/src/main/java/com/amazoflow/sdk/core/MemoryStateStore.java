package com.amazoflow.sdk.core;

import org.json.JSONObject;

/**
 * In-memory {@link StateStore}. Each load and save works on a copy, so callers never share a
 * mutable object with the store. Thread-safe.
 */
public final class MemoryStateStore implements StateStore {
    private JSONObject state;

    /** Creates an empty store. */
    public MemoryStateStore() {
        this(null);
    }

    /**
     * Creates a store holding a copy of {@code initial}.
     *
     * @param initial initial state, or null for an empty store
     */
    public MemoryStateStore(JSONObject initial) {
        this.state = copyOf(initial);
    }

    @Override
    public synchronized JSONObject load() {
        return copyOf(state);
    }

    @Override
    public synchronized void save(JSONObject newState) {
        state = copyOf(newState);
    }

    /** Deep copy through the JSON text form; null becomes an empty object. */
    static JSONObject copyOf(JSONObject source) {
        if (source == null) return new JSONObject();
        return new JSONObject(source.toString());
    }
}
