package com.amazoflow.sdk.core;

import org.json.JSONObject;

/** Small key-value state (installation id, user id, stored app version, ...). Thread-safe. */
public interface StateStore {
    /** Returns the stored object, or an empty object when nothing usable is stored. Never null. */
    JSONObject load();

    /** Replaces the stored object. */
    void save(JSONObject state);
}
