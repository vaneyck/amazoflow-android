package com.amazoflow.sdk.core;

import java.util.GregorianCalendar;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ISO-8601 UTC timestamps as used on the wire, e.g. {@code 2026-12-02T18:00:03.120Z}. Port of the Dart
 * {@code clock.dart} {@code isoUtc}. Uses {@link SimpleDateFormat} in UTC with {@link Locale#US}.
 */
public final class IsoTime {

    private static final Pattern ISO = Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d+))?(Z|[+-]\\d{2}:\\d{2})");
    private static final String OUT_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'";
    private static final String CORE_PATTERN = "yyyy-MM-dd'T'HH:mm:ss";

    private IsoTime() {
    }

    /**
     * Formats epoch milliseconds as a UTC timestamp with exactly three fractional digits.
     *
     * @param epochMillis milliseconds since the Unix epoch
     * @return for example {@code 2026-12-02T18:00:03.120Z}
     */
    public static String format(long epochMillis) {
        SimpleDateFormat f = new SimpleDateFormat(OUT_PATTERN, Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(epochMillis));
    }

    /**
     * Parses an ISO-8601 timestamp with a mandatory zone ({@code Z} or {@code +hh:mm} / {@code -hh:mm}), with or
     * without fractional seconds. Fractions beyond milliseconds are truncated.
     *
     * @param text the timestamp; null is allowed
     * @return epoch milliseconds, or null when the text is not a valid timestamp
     */
    public static Long parse(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = ISO.matcher(text);
        if (!m.matches()) {
            return null;
        }
        String zone = m.group(8);
        long offsetMillis = 0;
        if (!"Z".equals(zone)) {
            int sign = zone.charAt(0) == '-' ? -1 : 1;
            int hh = Integer.parseInt(zone.substring(1, 3));
            int mm = Integer.parseInt(zone.substring(4, 6));
            if (hh > 23 || mm > 59) {
                return null;
            }
            offsetMillis = sign * (hh * 60L + mm) * 60_000L;
        }
        long millis = 0;
        String fraction = m.group(7);
        if (fraction != null) {
            millis = Integer.parseInt((fraction + "00").substring(0, 3));
        }
        String core = m.group(1) + "-" + m.group(2) + "-" + m.group(3) + "T"
                + m.group(4) + ":" + m.group(5) + ":" + m.group(6);
        SimpleDateFormat f = new SimpleDateFormat(CORE_PATTERN, Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        f.setLenient(false);
        try {
            long base = f.parse(core).getTime();
            return base + millis - offsetMillis;
        } catch (ParseException e) {
            return null;
        }
    }

    private static final Pattern ISO_LENIENT = Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})"
                    + "(?:[Tt ](\\d{2}):(\\d{2})(?::(\\d{2})(?:[.,](\\d+))?)?"
                    + "(Z|z|([+-])(\\d{2})(?::?(\\d{2}))?)?)?");

    /**
     * Lenient reader (Dart {@code DateTime.tryParse} forms; no zone means UTC) for timestamps written by other code paths. The strict {@link #parse} is for the SDK wire format. Returns epoch
     * milliseconds, or null when the text is not a valid date.
     */
    public static Long parseLenient(String text) {
        Matcher m = ISO_LENIENT.matcher(text);
        if (!m.matches()) {
            return null;
        }
        try {
            GregorianCalendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            cal.setLenient(false);
            cal.clear();
            cal.set(Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2)) - 1,
                    Integer.parseInt(m.group(3)),
                    m.group(4) == null ? 0 : Integer.parseInt(m.group(4)),
                    m.group(5) == null ? 0 : Integer.parseInt(m.group(5)),
                    m.group(6) == null ? 0 : Integer.parseInt(m.group(6)));
            cal.set(GregorianCalendar.MILLISECOND, fractionMillis(m.group(7)));
            long millis = cal.getTimeInMillis();

            if (m.group(9) != null) {
                int oh = Integer.parseInt(m.group(10));
                int om = m.group(11) == null ? 0 : Integer.parseInt(m.group(11));
                if (oh > 23 || om > 59) {
                    return null;
                }
                int offsetMinutes = oh * 60 + om;
                if ("-".equals(m.group(9))) {
                    offsetMinutes = -offsetMinutes;
                }
                millis -= offsetMinutes * 60000L;
            }
            return millis;
        } catch (IllegalArgumentException e) {
            return null;
        }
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
