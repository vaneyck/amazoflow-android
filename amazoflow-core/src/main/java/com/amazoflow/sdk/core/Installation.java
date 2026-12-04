package com.amazoflow.sdk.core;

import org.json.JSONObject;

/** Persisted installation id, created on first use (Dart {@code ensureInstallationId}). */
public final class Installation {
    /** State key holding the installation id. */
    static final String KEY = "installationId";

    /** Supplies a new id when none is stored (a UUID v4 in production). */
    public interface IdGenerator {
        String next();
    }

    private Installation() {
    }

    /** Same as {@link #ensureId(JSONObject, StateStore, IdGenerator)} with a UUID v4 generator. */
    public static String ensureId(JSONObject state, StateStore store) {
        return ensureId(state, store, new IdGenerator() {
            @Override
            public String next() {
                return UuidUtil.v4();
            }
        });
    }

    /**
     * Returns the stored installation id, or generates, stores and returns a new one. A stored
     * value counts only when it is a String of at least 8 characters.
     *
     * @param state the state object, updated in place when a new id is generated
     * @param store where the state is saved after generating an id
     * @param generate the id generator
     * @return the installation id
     */
    public static String ensureId(JSONObject state, StateStore store, IdGenerator generate) {
        Object existing = state.opt(KEY);
        if (existing instanceof String && ((String) existing).length() >= 8) {
            return (String) existing;
        }
        String id = generate.next();
        state.put(KEY, id);
        store.save(state);
        return id;
    }
}
