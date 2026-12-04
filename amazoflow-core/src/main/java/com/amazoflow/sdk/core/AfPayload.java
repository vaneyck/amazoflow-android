package com.amazoflow.sdk.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * Pure parser for the AmazoFlow {@code af} push data value (M2 contract section 2).
 *
 * <p>Takes strings and JSON only. It imports no platform types, so the JVM tests run
 * without the Android SDK. Moved from the Flutter plugin's Android module unchanged in
 * behaviour.
 */
public final class AfPayload {
    /** Data key the server writes the payload under. */
    public static final String DATA_KEY = "af";
    /** Key of the native pending-events queue in the key-value store. */
    public static final String PENDING_KEY = "af_pending_events";

    /** Payloads larger than this (in chars) are rejected outright. */
    public static final int MAX_RAW_CHARS = 4096;
    /** A deep link longer than this is dropped, and the event is kept without it. */
    public static final int MAX_DL_CHARS = 2048;
    /** Opaque metadata longer than this (as JSON text) is dropped, the event is kept. */
    public static final int MAX_M_CHARS = 1024;
    /** The queue keeps at most this many events; the oldest are dropped first. */
    public static final int MAX_PENDING = 100;

    private static final int VERSION = 1;
    private static final Pattern NID = Pattern.compile("n_[a-z2-7]{20}");

    /** Notification id, {@code n_} followed by 20 characters of [a-z2-7]. */
    public final String nid;
    /** The server's deep link, or null when absent or dropped. Not validated here. */
    public final String dl;
    /** Opaque metadata object, or null when absent or dropped. Echoed, never read. */
    public final JSONObject m;

    private AfPayload(String nid, String dl, JSONObject m) {
        this.nid = nid;
        this.dl = dl;
        this.m = m;
    }

    /**
     * Parses the raw {@code af} value. Returns null when the payload is unusable: empty,
     * oversized, malformed JSON, wrong {@code v}, or a missing or malformed {@code nid}.
     *
     * @param raw the raw string value of the {@code af} data key, may be null
     * @return the parsed payload, or null when unusable
     */
    public static AfPayload parse(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_RAW_CHARS) {
            return null;
        }
        JSONObject root;
        try {
            root = new JSONObject(raw);
        } catch (JSONException e) {
            return null;
        }

        Object version = root.opt("v");
        if (!(version instanceof Integer) || (Integer) version != VERSION) {
            return null;
        }

        Object nidValue = root.opt("nid");
        if (!(nidValue instanceof String) || !NID.matcher((String) nidValue).matches()) {
            return null;
        }

        String dl = null;
        Object dlValue = root.opt("dl");
        if (dlValue instanceof String) {
            String candidate = (String) dlValue;
            if (!candidate.isEmpty() && candidate.length() <= MAX_DL_CHARS) {
                dl = candidate;
            }
        }

        JSONObject m = root.optJSONObject("m");
        if (m != null && m.toString().length() > MAX_M_CHARS) {
            m = null;
        }

        return new AfPayload((String) nidValue, dl, m);
    }

    /**
     * Builds the pending {@code opened} event {nid, ts, origin, dl?, m?}.
     *
     * @param capturedAtMs capture time, epoch milliseconds
     * @return the pending event object
     * @throws JSONException if the metadata cannot be copied into the event
     */
    public JSONObject toPendingEvent(long capturedAtMs) throws JSONException {
        JSONObject event = new JSONObject();
        event.put("nid", nid);
        event.put("ts", isoUtc(capturedAtMs));
        event.put("origin", "push");
        if (dl != null) {
            event.put("dl", dl);
        }
        if (m != null) {
            event.put("m", m);
        }
        return event;
    }

    /**
     * Appends an event to the queue JSON array and returns the new queue JSON. An event
     * whose {@code nid} is already queued is not added again. When the queue is full the
     * oldest events are dropped. A corrupt queue is replaced by an empty one.
     *
     * @param queueJson the current queue text, may be null
     * @param event the event to append
     * @return the new queue as JSON text
     */
    public static String appendPending(String queueJson, JSONObject event) {
        JSONArray existing = parsePendingQueue(queueJson);

        String nid = event.optString("nid");
        for (int i = 0; i < existing.length(); i++) {
            JSONObject item = existing.optJSONObject(i);
            if (item != null && nid.equals(item.optString("nid"))) {
                return existing.toString();
            }
        }

        JSONArray next = new JSONArray();
        int skip = Math.max(0, existing.length() + 1 - MAX_PENDING);
        for (int i = skip; i < existing.length(); i++) {
            next.put(existing.opt(i));
        }
        next.put(event);
        return next.toString();
    }

    /**
     * Parses the queue JSON. A missing or corrupt queue is an empty array.
     *
     * @param queueJson the queue text, may be null
     * @return the queue as an array, never null
     */
    public static JSONArray parsePendingQueue(String queueJson) {
        if (queueJson == null) {
            return new JSONArray();
        }
        try {
            return new JSONArray(queueJson);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static String isoUtc(long epochMs) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(epochMs));
    }
}
