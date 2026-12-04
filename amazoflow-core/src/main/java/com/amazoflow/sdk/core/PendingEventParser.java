package com.amazoflow.sdk.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes one raw pending event from {@link PendingEventSource}. Port of the Dart
 * {@code parsePendingEvent} and its helpers.
 *
 * <p>The two platforms store different shapes: Android has an ISO {@code ts} and no
 * {@code type} (always an open); iOS has {@code type}, {@code at} in epoch milliseconds,
 * {@code actionId}, and {@code m} as JSON text. Both shapes are accepted.
 *
 * <p>Known deviations from Dart's {@code DateTime.tryParse}: a timestamp with no zone designator
 * is read as UTC (Dart reads it as local time), and a date-only value is read as UTC midnight.
 * Dart's lenient extras (space-free forms with unusual separators, week dates) are not accepted.
 */
public final class PendingEventParser {
    private static final Pattern NID = Pattern.compile("n_[a-z2-7]{20}");
    private static final Set<String> EVENT_TYPES = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList("opened", "action_tapped", "dismissed")));

    /**
     * ISO-8601 date with an optional time and zone. Groups: 1 year, 2 month, 3 day, 4 hour,
     * 5 minute, 6 second, 7 fraction, 8 whole zone, 9 zone sign, 10 zone hour, 11 zone minute.
     */
    private static final Pattern ISO = Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})"
                    + "(?:[Tt ](\\d{2}):(\\d{2})(?::(\\d{2})(?:[.,](\\d+))?)?"
                    + "(Z|z|([+-])(\\d{2})(?::?(\\d{2}))?)?)?");

    private PendingEventParser() {
    }

    /**
     * Normalizes one event from {@code drainPendingEvents}.
     *
     * @param raw the raw event object, may be null
     * @param fallbackAtMillis time to use when the event has no usable time, epoch milliseconds
     * @return the normalized event, or null when it cannot be used
     */
    public static PendingEvent parse(JSONObject raw, long fallbackAtMillis) {
        if (raw == null) {
            return null;
        }

        Object nid = raw.opt("nid");
        if (!(nid instanceof String) || !NID.matcher((String) nid).matches()) {
            return null;
        }

        Object typeValue = raw.opt("type");
        String type;
        if (typeValue == null || typeValue == JSONObject.NULL) {
            type = "opened";
        } else if (typeValue instanceof String && EVENT_TYPES.contains(typeValue)) {
            type = (String) typeValue;
        } else {
            return null;
        }

        String actionId = null;
        if ("action_tapped".equals(type)) {
            Object a = raw.opt("actionId");
            if (!(a instanceof String) || ((String) a).isEmpty() || ((String) a).indexOf('|') >= 0) {
                return null;
            }
            actionId = (String) a;
        }

        long at = timeOf(raw, fallbackAtMillis);

        Object dl = raw.opt("dl");
        String deepLink = dl instanceof String && !((String) dl).isEmpty() ? (String) dl : null;

        return new PendingEvent((String) nid, type, at, actionId, deepLink, metadataOf(raw.opt("m")));
    }

    /** {@code ts} as ISO-8601 when it parses, else {@code at} as epoch milliseconds, else the fallback. */
    private static long timeOf(JSONObject raw, long fallbackAtMillis) {
        Object ts = raw.opt("ts");
        if (ts instanceof String) {
            Long parsed = IsoTime.parseLenient((String) ts);
            if (parsed != null) {
                return parsed;
            }
        }
        Object at = raw.opt("at");
        if (at instanceof Number) {
            return ((Number) at).longValue();
        }
        return fallbackAtMillis;
    }

    /** The {@code m} value as an object: a JSON object, or a string holding one. Else null. */
    private static JSONObject metadataOf(Object m) {
        if (m instanceof JSONObject) {
            return (JSONObject) m;
        }
        if (m instanceof String) {
            try {
                return new JSONObject((String) m);
            } catch (JSONException e) {
                return null;
            }
        }
        return null;
    }


    /** First three digits of a fraction, right-padded with zeros, as milliseconds. */
    private static int fractionMillis(String digits) {
        if (digits == null) {
            return 0;
        }
        StringBuilder sb = new StringBuilder(digits.length() >= 3 ? digits.substring(0, 3) : digits);
        while (sb.length() < 3) {
            sb.append('0');
        }
        return Integer.parseInt(sb.toString());
    }
}
