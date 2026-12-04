package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class IsoTimeTest {

    /** 2026-12-02T18:00:03.120Z (verified with date -u -d @1796234403). */
    private static final long REF_MILLIS = 1796234403120L;

    @Test
    void formatsWithThreeFractionalDigits() {
        assertEquals("2026-12-02T18:00:03.120Z", IsoTime.format(REF_MILLIS));
        assertEquals("1970-01-01T00:00:00.000Z", IsoTime.format(0L));
    }

    @Test
    void formatsNegativeEpochBeforeUnixEpoch() {
        assertEquals("1969-12-31T23:59:59.999Z", IsoTime.format(-1L));
    }

    @Test
    void parsesWithFractionalSeconds() {
        assertEquals(Long.valueOf(REF_MILLIS), IsoTime.parse("2026-12-02T18:00:03.120Z"));
    }

    @Test
    void parsesWithoutFractionalSeconds() {
        assertEquals(Long.valueOf(1796234403000L), IsoTime.parse("2026-12-02T18:00:03Z"));
    }

    @Test
    void parsesPositiveAndNegativeOffsets() {
        assertEquals(Long.valueOf(REF_MILLIS), IsoTime.parse("2026-12-02T21:00:03.120+03:00"));
        assertEquals(Long.valueOf(REF_MILLIS), IsoTime.parse("2026-12-02T13:00:03.120-05:00"));
        assertEquals(Long.valueOf(1796234403000L), IsoTime.parse("2026-12-02T23:30:03+05:30"));
    }

    @Test
    void fractionDigitsOtherThanThreeAreTruncatedOrPadded() {
        assertEquals(Long.valueOf(1796234403100L), IsoTime.parse("2026-12-02T18:00:03.1Z"));
        assertEquals(Long.valueOf(1796234403120L), IsoTime.parse("2026-12-02T18:00:03.12Z"));
        assertEquals(Long.valueOf(1796234403123L), IsoTime.parse("2026-12-02T18:00:03.123456Z"));
    }

    @Test
    void roundTripsFormatAndParse() {
        long[] samples = {0L, -1L, REF_MILLIS, 951782400000L, 4102444799999L};
        for (long ms : samples) {
            assertEquals(Long.valueOf(ms), IsoTime.parse(IsoTime.format(ms)), IsoTime.format(ms));
        }
    }

    @Test
    void rejectsInvalidText() {
        assertNull(IsoTime.parse(null));
        assertNull(IsoTime.parse(""));
        assertNull(IsoTime.parse("garbage"));
        assertNull(IsoTime.parse("2026-12-02 18:00:03Z"));
        assertNull(IsoTime.parse("2026-12-02T18:00:03"));
        assertNull(IsoTime.parse("2026-12-02T18:00:03.120"));
        assertNull(IsoTime.parse("2026-12-02T18:00:03+3:00"));
        assertNull(IsoTime.parse("2026-12-02T18:00:03+03:60"));
        assertNull(IsoTime.parse("2026-12-02T18:00:03+24:00"));
    }

    @Test
    void rejectsOutOfRangeFields() {
        assertNull(IsoTime.parse("2026-02-30T00:00:00Z"));
        assertNull(IsoTime.parse("2026-13-01T00:00:00Z"));
        assertNull(IsoTime.parse("2026-12-02T24:00:00Z"));
        assertNull(IsoTime.parse("2026-12-02T18:60:00Z"));
        assertNull(IsoTime.parse("2026-12-02T18:00:60Z"));
    }

    @Test
    void acceptsLeapDayInLeapYearOnly() {
        assertEquals(Long.valueOf(951782400000L), IsoTime.parse("2000-02-29T00:00:00Z"));
        assertNull(IsoTime.parse("2001-02-29T00:00:00Z"));
    }
}
