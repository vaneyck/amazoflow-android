package com.amazoflow.sdk.core;

/** String key-value persistence with commit semantics (SharedPreferences on Android). */
public interface KeyValueStore {
    /** Returns the value, or null. */
    String getString(String key);

    /** Writes synchronously: the value is on disk when the call returns. */
    void putString(String key, String value);

    void remove(String key);
}
