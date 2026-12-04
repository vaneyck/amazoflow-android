package com.amazoflow.sdk.core;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Device profile building, canonical JSON, hashing and deltas. Port of the Dart {@code profile.dart}
 * functions {@code buildProfile}, {@code canonicalJson}, {@code profileHash} and {@code profileDelta}.
 *
 * <p>A profile has up to six groups: {@code app}, {@code device}, {@code locale}, {@code notifications},
 * {@code push} and {@code environment}. Empty values and empty strings are omitted; an empty group is
 * dropped.
 */
public final class Profile {

    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final long FNV_OFFSET = 0x811c9dc5L;
    private static final long FNV_PRIME = 0x01000193L;
    private static final long MASK_32 = 0xffffffffL;

    private Profile() {
    }

    /**
     * Builds a profile from raw device facts.
     *
     * @param raw         device facts; null fields are omitted
     * @param pushToken   FCM token, or null / empty for none
     * @param firstOpenAt ISO-8601 time of the first open, or null
     * @param sdkWrapper  {@code ios}, {@code android} or an override such as {@code flutter}
     * @return the profile object
     */
    public static JSONObject build(RawDeviceInfo raw, String pushToken, String firstOpenAt, String sdkWrapper) {
        JSONObject app = new JSONObject();
        putIfPresent(app, "appId", raw.appId);
        putIfPresent(app, "appVersion", raw.appVersion);
        putIfPresent(app, "appBuild", raw.appBuild);
        put(app, "sdkVersion", SdkVersion.SDK);
        put(app, "sdkWrapper", sdkWrapper);
        putIfPresent(app, "firstOpenAt", firstOpenAt);

        JSONObject device = new JSONObject();
        putIfPresent(device, "platform", raw.platform);
        putIfPresent(device, "osVersion", raw.osVersion);
        putIfPresent(device, "manufacturer", raw.manufacturer);
        putIfPresent(device, "model", raw.model);

        JSONObject locale = new JSONObject();
        putIfPresent(locale, "timezone", raw.timezone);
        if (raw.utcOffsetMinutes != null) put(locale, "utcOffsetMinutes", raw.utcOffsetMinutes);
        if (!raw.locales.isEmpty()) {
            String first = raw.locales.get(0);
            put(locale, "locale", first);
            JSONArray languages = new JSONArray();
            for (String tag : raw.locales) languages.put(tag);
            put(locale, "languages", languages);
            String[] parts = first.split("-", -1);
            String region = parts.length > 1 ? parts[parts.length - 1] : null;
            if (region != null && region.length() == 2) {
                put(locale, "region", region.toUpperCase(Locale.ROOT));
            }
        }

        JSONObject notifications = new JSONObject();
        putIfPresent(notifications, "authorization", raw.notificationAuthorization);

        JSONObject push = new JSONObject();
        boolean hasToken = pushToken != null && pushToken.length() > 0;
        put(push, "provider", hasToken ? "fcm" : "none");
        if (hasToken) put(push, "token", pushToken);

        JSONObject environment = new JSONObject();
        if (raw.darkMode != null) put(environment, "darkMode", raw.darkMode);
        if (raw.textScale != null && isFinite(raw.textScale)) put(environment, "textScale", raw.textScale);

        JSONObject out = new JSONObject();
        putGroup(out, "app", app);
        putGroup(out, "device", device);
        putGroup(out, "locale", locale);
        putGroup(out, "notifications", notifications);
        putGroup(out, "push", push);
        putGroup(out, "environment", environment);
        return out;
    }

    /**
     * Canonical JSON with object keys sorted, so equal values produce equal text. Accepts
     * {@link JSONObject}, {@link JSONArray}, {@link Map}, {@link Collection}, strings, numbers,
     * booleans and null.
     *
     * @param value the value to encode
     * @return the canonical text
     */
    public static String canonicalJson(Object value) {
        StringBuilder sb = new StringBuilder();
        appendCanonical(sb, value);
        return sb.toString();
    }

    /**
     * Stable 32-bit FNV-1a hash of the canonical form of {@code profile}, as eight lower-case hex digits.
     *
     * @param profile the profile
     * @return the hash
     */
    public static String hash(JSONObject profile) {
        byte[] bytes = canonicalJson(profile).getBytes(UTF_8);
        long h = FNV_OFFSET;
        for (byte b : bytes) {
            h ^= (b & 0xff);
            h = (h * FNV_PRIME) & MASK_32;
        }
        String hex = Long.toHexString(h);
        StringBuilder padded = new StringBuilder(8);
        for (int i = hex.length(); i < 8; i++) padded.append('0');
        return padded.append(hex).toString();
    }

    /**
     * The groups of {@code current} that differ from {@code previous}. A changed group is sent whole.
     *
     * @param previous the last profile sent
     * @param current  the profile now
     * @return the changed groups; empty when nothing changed
     */
    public static JSONObject delta(JSONObject previous, JSONObject current) {
        JSONObject delta = new JSONObject();
        Iterator<String> keys = current.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = current.opt(key);
            if (!canonicalJson(previous.opt(key)).equals(canonicalJson(value))) {
                put(delta, key, value);
            }
        }
        return delta;
    }

    private static void appendCanonical(StringBuilder sb, Object value) {
        if (value == null || value == JSONObject.NULL) {
            sb.append("null");
        } else if (value instanceof JSONObject) {
            JSONObject obj = (JSONObject) value;
            List<String> keys = new ArrayList<String>();
            Iterator<String> it = obj.keys();
            while (it.hasNext()) keys.add(it.next());
            appendObject(sb, keys, obj);
        } else if (value instanceof Map) {
            TreeMap<String, Object> sorted = new TreeMap<String, Object>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                sorted.put(String.valueOf(e.getKey()), e.getValue());
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(JSONObject.quote(e.getKey())).append(':');
                appendCanonical(sb, e.getValue());
            }
            sb.append('}');
        } else if (value instanceof JSONArray) {
            JSONArray arr = (JSONArray) value;
            sb.append('[');
            for (int i = 0; i < arr.length(); i++) {
                if (i > 0) sb.append(',');
                appendCanonical(sb, arr.opt(i));
            }
            sb.append(']');
        } else if (value instanceof Collection) {
            sb.append('[');
            boolean first = true;
            for (Object item : (Collection<?>) value) {
                if (!first) sb.append(',');
                first = false;
                appendCanonical(sb, item);
            }
            sb.append(']');
        } else if (value instanceof String) {
            sb.append(JSONObject.quote((String) value));
        } else if (value instanceof Boolean) {
            sb.append(((Boolean) value).booleanValue() ? "true" : "false");
        } else if (value instanceof Number) {
            sb.append(numberText((Number) value));
        } else {
            sb.append(JSONObject.quote(String.valueOf(value)));
        }
    }

    private static void appendObject(StringBuilder sb, List<String> keys, JSONObject obj) {
        Collections.sort(keys);
        sb.append('{');
        boolean first = true;
        for (String k : keys) {
            if (!first) sb.append(',');
            first = false;
            sb.append(JSONObject.quote(k)).append(':');
            appendCanonical(sb, obj.opt(k));
        }
        sb.append('}');
    }

    private static String numberText(Number n) {
        try {
            return JSONObject.numberToString(n);
        } catch (Exception e) {
            // NaN and infinities have no JSON form; they encode as null.
            return "null";
        }
    }

    private static boolean isFinite(double d) {
        return !Double.isNaN(d) && !Double.isInfinite(d);
    }

    /** Adds {@code group} under {@code key} only when it has at least one entry. */
    private static void putGroup(JSONObject out, String key, JSONObject group) {
        if (group.length() > 0) put(out, key, group);
    }

    /** Adds the value unless it is null or the empty string. */
    private static void putIfPresent(JSONObject target, String key, String value) {
        if (value != null && value.length() > 0) put(target, key, value);
    }

    /**
     * Stores a value. org.json rejects only non-finite numbers and null keys; those cannot come from
     * the device facts, so a failure leaves the field out instead of throwing.
     */
    private static void put(JSONObject target, String key, Object value) {
        try {
            target.put(key, value);
        } catch (Exception ignored) {
            // Not representable in JSON: the field is omitted.
        }
    }
}
