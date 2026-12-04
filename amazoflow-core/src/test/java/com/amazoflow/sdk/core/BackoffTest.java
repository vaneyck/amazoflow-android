package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.junit.jupiter.api.Test;

/** Port of test/sync_client_test.dart, group "Backoff", plus extra checks of the obsolete date forms. */
class BackoffTest {

    @Test
    void doublesFromOneSecondWithJitterAndCapsAtTenMinutes() {
        Backoff b = new Backoff(new Random(1), 1000L, 600000L);
        for (int attempt = 0; attempt < 15; attempt++) {
            long cap = Math.min(600000L, 1000L * (1L << attempt));
            long d = b.nextMillis(null);
            assertTrue(d >= cap / 2 && d <= cap, "attempt " + attempt + ": " + d + " not in [" + (cap / 2) + ", " + cap + "]");
        }
    }

    @Test
    void retryAfterWinsWhenLongerResetStartsOver() {
        Backoff b = new Backoff(new Random(1), 1000L, 600000L);
        assertEquals(90000L, b.nextMillis(90000L));
        b.reset();
        assertTrue(b.nextMillis(null) <= 1000L);
    }

    @Test
    void shorterRetryAfterDoesNotShortenTheJitter() {
        Backoff b = new Backoff(new Random(1), 1000L, 600000L);
        // Attempt 3 has a cap of 8000 ms, so the jittered delay is at least 4000 ms.
        for (int i = 0; i < 3; i++) {
            b.nextMillis(null);
        }
        assertTrue(b.nextMillis(5L) >= 4000L);
    }

    @Test
    void parsesRetryAfterDates() {
        long now = IsoTime.parse("2026-12-02T12:00:00.000Z");
        assertEquals(Long.valueOf(60000L), Backoff.parseRetryAfter("Wed, 02 Dec 2026 12:01:00 GMT", now));
        assertNull(Backoff.parseRetryAfter("nonsense", now));
    }

    @Test
    void parsesObsoleteDateFormatsAndClampsNegatives() {
        long now = IsoTime.parse("2026-12-02T12:00:00.000Z");
        // RFC 850
        assertEquals(Long.valueOf(60000L), Backoff.parseRetryAfter("Wednesday, 02-Dec-26 12:01:00 GMT", now));
        // asctime
        assertEquals(Long.valueOf(60000L), Backoff.parseRetryAfter("Wed Dec  2 12:01:00 2026", now));
        // a date in the past clamps to zero
        assertEquals(Long.valueOf(0L), Backoff.parseRetryAfter("Wed, 02 Dec 2026 11:00:00 GMT", now));
        // integer seconds, negative clamps to zero
        assertEquals(Long.valueOf(42000L), Backoff.parseRetryAfter("42", now));
        assertEquals(Long.valueOf(0L), Backoff.parseRetryAfter("-5", now));
        assertNull(Backoff.parseRetryAfter(null, now));
    }
}
