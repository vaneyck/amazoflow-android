package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class PendingEventParserTest {
    private static final String NID = "n_abcdefghijklmnopqrst";
    private static final String NID2 = "n_abcdefghijklmnopqrsu";
    /** 2026-12-02T12:00:00.000Z */
    private static final long T_NOON = 1796212800000L;
    private static final long FALLBACK = T_NOON;

    /** Event as the Android store writes it: ISO {@code ts}, no {@code type}, {@code m} as text. */
    private static JSONObject androidEvent(String nid, String ts, String dl, String mText)
            throws Exception {
        JSONObject o = new JSONObject().put("nid", nid).put("ts", ts).put("origin", "push");
        if (dl != null) {
            o.put("dl", dl);
        }
        if (mText != null) {
            o.put("m", mText);
        }
        return o;
    }

    /** Event as the iOS store writes it: {@code type}, {@code at} in epoch ms, {@code m} as text. */
    private static JSONObject iosEvent(String nid, String type, long atMs, String actionId,
                                       String dl, String mText) throws Exception {
        JSONObject o = new JSONObject().put("type", type).put("nid", nid).put("at", atMs);
        if (actionId != null) {
            o.put("actionId", actionId);
        }
        if (dl != null) {
            o.put("dl", dl);
        }
        if (mText != null) {
            o.put("m", mText);
        }
        return o;
    }

    @Test
    void parserAcceptsBothPlatformShapes() throws Exception {
        PendingEvent android = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T12:00:00.000Z", "https://a.test", "{\"k\":\"v\"}"),
                FALLBACK);
        assertNotNull(android);
        assertEquals("opened", android.type);
        assertEquals("https://a.test", android.deepLink);
        assertTrue(android.isOpen());
        assertEquals(T_NOON, android.atMillis);

        PendingEvent ios = PendingEventParser.parse(
                iosEvent(NID, "dismissed", T_NOON, null, null, "{\"k\":\"v\"}"), FALLBACK);
        assertNotNull(ios);
        assertEquals("dismissed", ios.type);
        assertFalse(ios.isOpen());
        assertEquals("v", ios.metadata.getString("k"));
        assertEquals(T_NOON, ios.atMillis);
    }

    @Test
    void iosEpochMillisecondsAreKeptExactly() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                iosEvent(NID, "opened", 1796212800500L, null, null, null), FALLBACK);
        assertNotNull(e);
        assertEquals(1796212800500L, e.atMillis);
    }

    @Test
    void isoTimestampWithFractionIsParsed() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T12:00:00.500Z", null, null), FALLBACK);
        assertEquals(T_NOON + 500, e.atMillis);
    }

    @Test
    void isoTimestampWithFewerFractionDigitsIsParsed() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T12:00:00.5Z", null, null), FALLBACK);
        assertEquals(T_NOON + 500, e.atMillis);
    }

    @Test
    void isoTimestampWithoutFractionIsParsed() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T12:00:00Z", null, null), FALLBACK);
        assertEquals(T_NOON, e.atMillis);
    }

    @Test
    void isoTimestampWithOffsetIsConvertedToUtc() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T13:00:00+01:00", null, null), FALLBACK);
        assertEquals(T_NOON, e.atMillis);
        PendingEvent west = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T07:00:00-05:00", null, null), FALLBACK);
        assertEquals(T_NOON, west.atMillis);
    }

    @Test
    void dateOnlyTimestampIsUtcMidnight() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02", null, null), FALLBACK);
        assertEquals(T_NOON - 12L * 3600_000L, e.atMillis);
    }

    @Test
    void unusableTimeFallsBackToTheGivenTime() throws Exception {
        PendingEvent garbage = PendingEventParser.parse(
                androidEvent(NID2, "garbage", null, null), FALLBACK);
        assertNotNull(garbage);
        assertEquals(FALLBACK, garbage.atMillis);

        PendingEvent impossibleDate = PendingEventParser.parse(
                androidEvent(NID2, "2026-02-30T12:00:00Z", null, null), FALLBACK);
        assertEquals(FALLBACK, impossibleDate.atMillis);
    }

    @Test
    void badTimestampFallsThroughToAtField() throws Exception {
        JSONObject raw = androidEvent(NID, "garbage", null, null).put("at", 1796212800500L);
        PendingEvent e = PendingEventParser.parse(raw, FALLBACK);
        assertEquals(1796212800500L, e.atMillis);
    }

    @Test
    void malformedEventsAreRejected() throws Exception {
        assertNull(PendingEventParser.parse(null, FALLBACK));
        assertNull(PendingEventParser.parse(new JSONObject().put("nid", "not-a-nid"), FALLBACK));
        assertNull(PendingEventParser.parse(new JSONObject().put("nid", "n_ABCDEFGHIJKLMNOPQRST"),
                FALLBACK));
        assertNull(PendingEventParser.parse(new JSONObject().put("type", "opened"), FALLBACK));
        assertNull(PendingEventParser.parse(new JSONObject().put("nid", 42), FALLBACK));
        assertNull(PendingEventParser.parse(iosEvent(NID, "exploded", T_NOON, null, null, null),
                FALLBACK));
        assertNull(PendingEventParser.parse(new JSONObject().put("nid", NID).put("type", 5),
                FALLBACK));
    }

    @Test
    void actionTappedNeedsAUsableActionId() throws Exception {
        assertNull(PendingEventParser.parse(
                iosEvent(NID, "action_tapped", T_NOON, null, null, null), FALLBACK));
        assertNull(PendingEventParser.parse(
                iosEvent(NID, "action_tapped", T_NOON, "", null, null), FALLBACK));
        assertNull(PendingEventParser.parse(
                iosEvent(NID, "action_tapped", T_NOON, "a|b", null, null), FALLBACK));
    }

    @Test
    void actionTappedKeepsItsActionId() throws Exception {
        PendingEvent reply = PendingEventParser.parse(
                iosEvent(NID, "action_tapped", T_NOON, "reply", null, null), FALLBACK);
        assertNotNull(reply);
        assertEquals("action_tapped", reply.type);
        assertEquals("reply", reply.actionId);
        assertTrue(reply.isOpen());
        assertEquals("reply", reply.toOpen().actionId);
    }

    @Test
    void actionIdIsIgnoredForOtherTypes() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                iosEvent(NID, "opened", T_NOON, "reply", null, null), FALLBACK);
        assertNull(e.actionId);
        PendingEvent d = PendingEventParser.parse(
                iosEvent(NID, "dismissed", T_NOON, "reply", null, null), FALLBACK);
        assertNull(d.actionId);
    }

    @Test
    void missingOrNullTypeMeansOpened() throws Exception {
        PendingEvent missing = PendingEventParser.parse(
                new JSONObject().put("nid", NID), FALLBACK);
        assertEquals("opened", missing.type);
        PendingEvent explicitNull = PendingEventParser.parse(
                new JSONObject().put("nid", NID).put("type", JSONObject.NULL), FALLBACK);
        assertEquals("opened", explicitNull.type);
    }

    @Test
    void emptyDeepLinkIsNull() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T12:00:00.000Z", "", null), FALLBACK);
        assertNull(e.deepLink);
    }

    @Test
    void metadataAsObjectOrJsonObjectTextIsKept() throws Exception {
        PendingEvent asObject = PendingEventParser.parse(
                new JSONObject().put("nid", NID).put("m", new JSONObject().put("a", 1)),
                FALLBACK);
        assertEquals(1, asObject.metadata.getInt("a"));

        PendingEvent asText = PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T12:00:00.000Z", null, "{\"a\":1}"), FALLBACK);
        assertEquals(1, asText.metadata.getInt("a"));
    }

    @Test
    void metadataThatIsNotAnObjectIsNull() throws Exception {
        assertNull(PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T12:00:00.000Z", null, "[1,2]"), FALLBACK).metadata);
        assertNull(PendingEventParser.parse(
                androidEvent(NID, "2026-12-02T12:00:00.000Z", null, "text"), FALLBACK).metadata);
        assertNull(PendingEventParser.parse(
                new JSONObject().put("nid", NID).put("m", 5), FALLBACK).metadata);
    }

    @Test
    void dismissedIsReceiptOnlyAndOpenedIsAnOpen() throws Exception {
        PendingEvent dismissed = PendingEventParser.parse(
                iosEvent(NID, "dismissed", T_NOON, null, null, null), FALLBACK);
        assertFalse(dismissed.isOpen());
        PendingEvent opened = PendingEventParser.parse(
                iosEvent(NID, "opened", T_NOON, null, null, null), FALLBACK);
        assertTrue(opened.isOpen());
    }

    @Test
    void toOpenCopiesEveryField() throws Exception {
        PendingEvent e = PendingEventParser.parse(
                iosEvent(NID, "opened", T_NOON, null, "https://a.test/x", "{\"k\":\"v\"}"),
                FALLBACK);
        NotificationOpen open = e.toOpen();
        assertEquals(NID, open.nid);
        assertEquals("opened", open.type);
        assertEquals(T_NOON, open.atMillis);
        assertNull(open.actionId);
        assertEquals("https://a.test/x", open.deepLink);
        assertEquals("v", open.metadata.getString("k"));
    }

    @Test
    void notificationOpenEqualityIgnoresMetadataKeyOrder() throws Exception {
        JSONObject a = new JSONObject().put("x", 1).put("y", "z");
        JSONObject b = new JSONObject().put("y", "z").put("x", 1);
        NotificationOpen one = new NotificationOpen(NID, "opened", T_NOON, null, null, a);
        NotificationOpen two = new NotificationOpen(NID, "opened", T_NOON, null, null, b);
        assertEquals(one, two);
        assertEquals(one.hashCode(), two.hashCode());

        NotificationOpen other = new NotificationOpen(NID, "opened", T_NOON, null, null,
                new JSONObject().put("x", 2));
        assertFalse(one.equals(other));
        assertFalse(one.equals(new NotificationOpen(NID, "opened", T_NOON, null, null, null)));
    }
}
