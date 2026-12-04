package com.amazoflow.sdk.android;

import android.content.Intent;

import com.amazoflow.sdk.core.AfPayload;
import com.amazoflow.sdk.core.PendingStore;

import org.json.JSONException;

/**
 * Captures a notification open from an intent into the pending queue. Port of the capture in the Flutter
 * plugin's {@code captureFrom}. Safe on null, never throws.
 */
public final class IntentCapture {

    private IntentCapture() {
    }

    /**
     * Reads the {@code af} extra, removes it so the same tap is not recorded twice, and appends an {@code opened}
     * event to the pending queue. An intent relaunched from history is ignored. Only the first call for an intent
     * with an {@code af} extra records it.
     *
     * <p>The queue write is synchronous (commit), so it runs on the calling thread, as in the Flutter plugin.
     *
     * @param intent     the intent, may be null
     * @param store      the pending queue, may be null
     * @param nowMillis  the capture time, epoch milliseconds
     * @return true when an event was queued
     */
    public static boolean capture(Intent intent, PendingStore store, long nowMillis) {
        try {
            if (intent == null || store == null) {
                return false;
            }
            if ((intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
                return false;
            }
            String raw = intent.getStringExtra(AfPayload.DATA_KEY);
            if (raw == null) {
                return false;
            }
            intent.removeExtra(AfPayload.DATA_KEY);
            return captureRaw(raw, store, nowMillis);
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * Parses a raw {@code af} value and queues it. The queue drops an event whose {@code nid} is already queued.
     *
     * @param raw       the raw payload, may be null
     * @param store     the pending queue
     * @param nowMillis the capture time, epoch milliseconds
     * @return true when an event was queued
     */
    static boolean captureRaw(String raw, PendingStore store, long nowMillis) {
        AfPayload payload = AfPayload.parse(raw);
        if (payload == null) {
            return false;
        }
        try {
            store.add(payload.toPendingEvent(nowMillis));
            return true;
        } catch (JSONException e) {
            return false;
        }
    }
}
