package com.amazoflow.sdk.android;

import android.content.Context;
import android.content.SharedPreferences;

import com.amazoflow.sdk.core.KeyValueStore;

/**
 * {@link KeyValueStore} over SharedPreferences. Writes use {@code commit()}, so each value is on disk when the
 * call returns, as the pending-event queue requires. The preferences file is opened on first use. Failures are
 * swallowed: a failed read is {@code null}, a failed write is lost.
 */
public final class SharedPrefsKeyValueStore implements KeyValueStore {

    /**
     * The preferences file the Flutter plugin's pending-event queue uses. The name keeps events queued by the
     * plugin readable by this store; renaming it would orphan them.
     */
    public static final String PREFS_NAME = "amazoflow_flutter_pending";

    private final Context context;
    private SharedPreferences prefs;

    /**
     * @param context an application context
     */
    public SharedPrefsKeyValueStore(Context context) {
        this.context = context;
    }

    private synchronized SharedPreferences prefs() {
        if (prefs == null) {
            prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        }
        return prefs;
    }

    @Override
    public String getString(String key) {
        try {
            return prefs().getString(key, null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public void putString(String key, String value) {
        try {
            prefs().edit().putString(key, value).commit();
        } catch (RuntimeException ignored) {
            // The write is lost; the queue keeps its previous value.
        }
    }

    @Override
    public void remove(String key) {
        try {
            prefs().edit().remove(key).commit();
        } catch (RuntimeException ignored) {
            // The removal is lost.
        }
    }
}
