package com.amazoflow.sdk.core;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Input validation. Port of the Dart {@code validation.dart}. Each method returns null when the input is valid,
 * or a short reason string when it must be dropped.
 */
public final class Validation {

    static final int MAX_EVENT_NAME_LENGTH = 64;
    static final int MAX_PROPERTY_COUNT = 50;
    static final int MAX_USER_ID_LENGTH = 256;
    private static final int MAX_JSON_DEPTH = 8;

    private Validation() {
    }

    /**
     * Checks an event name: non-empty and at most 64 characters.
     *
     * @param name the event name (null is treated as empty)
     * @return null when valid, otherwise the reason
     */
    public static String eventName(String name) {
        if (name == null || name.isEmpty()) {
            return "event name is empty";
        }
        if (name.length() > MAX_EVENT_NAME_LENGTH) {
            return "event name longer than " + MAX_EVENT_NAME_LENGTH + " characters";
        }
        return null;
    }

    /**
     * Checks event properties: at most 50 keys, every value JSON-compatible (nesting depth at most 8).
     *
     * @param properties the properties; null is valid
     * @return null when valid, otherwise the reason
     */
    public static String properties(Map<String, ?> properties) {
        if (properties == null) {
            return null;
        }
        if (properties.size() > MAX_PROPERTY_COUNT) {
            return "more than " + MAX_PROPERTY_COUNT + " properties";
        }
        for (Map.Entry<String, ?> e : properties.entrySet()) {
            if (!jsonCompatible(e.getValue(), 0)) {
                return "property \"" + e.getKey() + "\" is not JSON-compatible";
            }
        }
        return null;
    }

    /**
     * Checks user properties: non-empty, at most 50 keys, every value a JSON scalar.
     *
     * @param properties the user properties (null is treated as empty)
     * @return null when valid, otherwise the reason
     */
    public static String userProperties(Map<String, ?> properties) {
        if (properties == null || properties.isEmpty()) {
            return "no properties";
        }
        if (properties.size() > MAX_PROPERTY_COUNT) {
            return "more than " + MAX_PROPERTY_COUNT + " properties";
        }
        for (Map.Entry<String, ?> e : properties.entrySet()) {
            if (!isScalar(e.getValue())) {
                return "user property \"" + e.getKey() + "\" is not a JSON scalar";
            }
        }
        return null;
    }

    /**
     * Checks a user id: non-empty, at most 256 characters, no {@code /}.
     *
     * @param userId the user id (null is treated as empty)
     * @return null when valid, otherwise the reason
     */
    public static String userId(String userId) {
        if (userId == null || userId.isEmpty()) {
            return "userId is empty";
        }
        if (userId.length() > MAX_USER_ID_LENGTH) {
            return "userId longer than " + MAX_USER_ID_LENGTH + " characters";
        }
        if (userId.indexOf('/') >= 0) {
            return "userId contains \"/\"";
        }
        return null;
    }

    /**
     * Keeps only the traits the backend understands: {@code email}, {@code name} and {@code photoUrl}, when they
     * are non-empty Strings.
     *
     * @param traits the traits; null is allowed
     * @return the filtered traits, or null when the input is null or nothing survives
     */
    public static Map<String, Object> filterTraits(Map<String, ?> traits) {
        if (traits == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        String[] keys = {"email", "name", "photoUrl"};
        for (String k : keys) {
            Object v = traits.get(k);
            if (v instanceof String && !((String) v).isEmpty()) {
                out.put(k, v);
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static boolean isScalar(Object v) {
        if (v == null || v == JSONObject.NULL || v instanceof Boolean || v instanceof String) {
            return true;
        }
        return v instanceof Number && isFiniteNumber((Number) v);
    }

    private static boolean isFiniteNumber(Number n) {
        if (n instanceof Double) {
            double d = n.doubleValue();
            return !Double.isNaN(d) && !Double.isInfinite(d);
        }
        if (n instanceof Float) {
            float f = n.floatValue();
            return !Float.isNaN(f) && !Float.isInfinite(f);
        }
        return true;
    }

    private static boolean jsonCompatible(Object v, int depth) {
        if (depth > MAX_JSON_DEPTH) {
            return false;
        }
        if (isScalar(v)) {
            return true;
        }
        if (v instanceof List) {
            for (Object e : (List<?>) v) {
                if (!jsonCompatible(e, depth + 1)) {
                    return false;
                }
            }
            return true;
        }
        if (v instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!(e.getKey() instanceof String) || !jsonCompatible(e.getValue(), depth + 1)) {
                    return false;
                }
            }
            return true;
        }
        if (v instanceof JSONArray) {
            JSONArray arr = (JSONArray) v;
            for (int i = 0; i < arr.length(); i++) {
                if (!jsonCompatible(arr.opt(i), depth + 1)) {
                    return false;
                }
            }
            return true;
        }
        if (v instanceof JSONObject) {
            JSONObject obj = (JSONObject) v;
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                if (!jsonCompatible(obj.opt(keys.next()), depth + 1)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }
}
