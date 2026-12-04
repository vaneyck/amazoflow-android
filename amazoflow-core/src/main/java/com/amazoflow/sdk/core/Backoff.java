package com.amazoflow.sdk.core;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;
import java.util.TimeZone;

/**
 * Exponential backoff with jitter: 1 s doubling to 10 min. Port of the Dart {@code Backoff} and
 * {@code parseRetryAfter} in {@code sync_client.dart}.
 *
 * <p>The jittered delay lies in {@code [cap / 2, cap]} where {@code cap = min(max, base * 2^attempt)}.
 * A server supplied Retry-After wins when it is longer. Not thread-safe on its own; methods are
 * synchronized so a shared instance is still safe.
 */
public final class Backoff {

    /** Default base delay in milliseconds (Dart: 1 s). */
    public static final long DEFAULT_BASE_MS = 1000L;

    /** Default cap in milliseconds (Dart: 10 min). */
    public static final long DEFAULT_MAX_MS = 600000L;

    /** Shift limit for the doubling, as in Dart ({@code min(_attempt, 20)}). */
    private static final int MAX_SHIFT = 20;

    /** Largest seconds value whose millisecond conversion fits in a long. */
    private static final long MAX_RETRY_AFTER_SECONDS = Long.MAX_VALUE / 1000L;

    private static final String[] HTTP_DATE_FORMATS = {
        "EEE, dd MMM yyyy HH:mm:ss zzz",   // RFC 1123
        "EEEE, dd-MMM-yy HH:mm:ss zzz",    // RFC 850 (obsolete)
        "EEE MMM d HH:mm:ss yyyy",         // asctime (obsolete, no zone, always UTC)
    };

    private final Random random;
    private final long baseMs;
    private final long maxMs;
    private int attempt;

    /** Production backoff: {@code new Random()}, 1000 ms base, 600000 ms cap. */
    public Backoff() {
        this(new Random(), DEFAULT_BASE_MS, DEFAULT_MAX_MS);
    }

    /**
     * @param random source of jitter; seed it in tests
     * @param baseMs first delay's cap in milliseconds
     * @param maxMs upper bound of any delay in milliseconds
     */
    public Backoff(Random random, long baseMs, long maxMs) {
        this.random = random != null ? random : new Random();
        this.baseMs = baseMs;
        this.maxMs = maxMs;
    }

    /**
     * @return the number of delays handed out since the last {@link #reset()}
     */
    public synchronized int attempt() {
        return attempt;
    }

    /**
     * Returns the delay before the next try and advances the attempt counter.
     *
     * @param retryAfterMsOrNull server-supplied Retry-After in milliseconds, or null
     * @return the delay in milliseconds
     */
    public synchronized long nextMillis(Long retryAfterMsOrNull) {
        long cap = Math.min(maxMs, baseMs * (1L << Math.min(attempt, MAX_SHIFT)));
        attempt++;
        long jittered = Math.round(cap / 2.0 + random.nextDouble() * cap / 2.0);
        if (retryAfterMsOrNull != null && retryAfterMsOrNull.longValue() > jittered) {
            return retryAfterMsOrNull.longValue();
        }
        return jittered;
    }

    /** Starts the sequence over: the next delay is again at most one base period. */
    public synchronized void reset() {
        attempt = 0;
    }

    /**
     * Parses a Retry-After header value (Dart {@code parseRetryAfter}).
     *
     * <p>Integer seconds are accepted (negative values clamp to 0). Otherwise an HTTP date is
     * accepted in RFC 1123, RFC 850 or asctime form. A date in the past clamps to 0.
     *
     * @param value the header value; null is allowed
     * @param nowMillis the current time, epoch milliseconds
     * @return the delay in milliseconds, or null when the value is absent or unparseable
     */
    public static Long parseRetryAfter(String value, long nowMillis) {
        if (value == null) {
            return null;
        }
        String v = value.trim();
        try {
            long secs = Long.parseLong(v);
            if (secs <= 0) {
                return 0L;
            }
            return secs > MAX_RETRY_AFTER_SECONDS ? Long.MAX_VALUE : secs * 1000L;
        } catch (NumberFormatException notAnInteger) {
            // fall through to the date forms
        }
        Long at = parseHttpDate(v);
        if (at == null) {
            return null;
        }
        long delta = at.longValue() - nowMillis;
        return delta < 0 ? 0L : delta;
    }

    /** Parses an HTTP date in one of the three accepted forms, or returns null. */
    static Long parseHttpDate(String text) {
        for (String pattern : HTTP_DATE_FORMATS) {
            SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("GMT"));
            try {
                Date d = f.parse(text);
                if (d != null) {
                    return d.getTime();
                }
            } catch (ParseException notThisForm) {
                // try the next form
            }
        }
        return null;
    }
}
