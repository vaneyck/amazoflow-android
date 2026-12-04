package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class AfPayloadTest {
    private static final String NID = "n_tnji6ah25mqmngb45ept";

    @Test
    void parsesFullPayload() {
        AfPayload p = AfPayload.parse(
                "{\"v\":1,\"nid\":\"" + NID + "\",\"dl\":\"https://hideword.example/lesson/1\","
                        + "\"m\":{\"sourceId\":\"rem-001\",\"variant\":\"b\"}}");
        assertNotNull(p);
        assertEquals(NID, p.nid);
        assertEquals("https://hideword.example/lesson/1", p.dl);
        assertNotNull(p.m);
        assertEquals("rem-001", p.m.getString("sourceId"));
    }

    @Test
    void parsesMinimalPayloadWithoutDlOrM() {
        AfPayload p = AfPayload.parse("{\"v\":1,\"nid\":\"" + NID + "\"}");
        assertNotNull(p);
        assertEquals(NID, p.nid);
        assertNull(p.dl);
        assertNull(p.m);
    }

    @Test
    void ignoresUnknownKeys() {
        AfPayload p = AfPayload.parse("{\"v\":1,\"nid\":\"" + NID + "\",\"future\":[1,2]}");
        assertNotNull(p);
        assertEquals(NID, p.nid);
    }

    @Test
    void rejectsMissingNid() {
        assertNull(AfPayload.parse("{\"v\":1,\"dl\":\"https://a.example\"}"));
    }

    @Test
    void rejectsMalformedNid() {
        assertNull(AfPayload.parse("{\"v\":1,\"nid\":\"n_TNJI6AH25MQMNGB45EPT\"}"));
        assertNull(AfPayload.parse("{\"v\":1,\"nid\":\"n_short\"}"));
        assertNull(AfPayload.parse("{\"v\":1,\"nid\":42}"));
        assertNull(AfPayload.parse("{\"v\":1,\"nid\":\"x_tnji6ah25mqmngb45ept\"}"));
    }

    @Test
    void rejectsWrongVersion() {
        assertNull(AfPayload.parse("{\"v\":2,\"nid\":\"" + NID + "\"}"));
        assertNull(AfPayload.parse("{\"v\":0,\"nid\":\"" + NID + "\"}"));
        assertNull(AfPayload.parse("{\"nid\":\"" + NID + "\"}"));
        assertNull(AfPayload.parse("{\"v\":\"1\",\"nid\":\"" + NID + "\"}"));
    }

    @Test
    void rejectsMalformedJson() {
        assertNull(AfPayload.parse("{\"v\":1,\"nid\":"));
        assertNull(AfPayload.parse("not json"));
        assertNull(AfPayload.parse("[1,2,3]"));
    }

    @Test
    void rejectsNullAndEmpty() {
        assertNull(AfPayload.parse(null));
        assertNull(AfPayload.parse(""));
    }

    @Test
    void rejectsHugeValue() {
        StringBuilder huge = new StringBuilder("{\"v\":1,\"nid\":\"" + NID + "\",\"m\":\"");
        for (int i = 0; i < AfPayload.MAX_RAW_CHARS; i++) {
            huge.append('a');
        }
        huge.append("\"}");
        assertTrue(huge.length() > AfPayload.MAX_RAW_CHARS);
        assertNull(AfPayload.parse(huge.toString()));
    }

    @Test
    void dropsOversizedDeepLinkButKeepsEvent() {
        StringBuilder dl = new StringBuilder("https://a.example/");
        while (dl.length() <= AfPayload.MAX_DL_CHARS) {
            dl.append('x');
        }
        AfPayload p = AfPayload.parse("{\"v\":1,\"nid\":\"" + NID + "\",\"dl\":\"" + dl + "\"}");
        assertNotNull(p);
        assertEquals(NID, p.nid);
        assertNull(p.dl);
    }

    @Test
    void keepsDeepLinkAtLimit() {
        StringBuilder dl = new StringBuilder("https://a.example/");
        while (dl.length() < AfPayload.MAX_DL_CHARS) {
            dl.append('x');
        }
        AfPayload p = AfPayload.parse("{\"v\":1,\"nid\":\"" + NID + "\",\"dl\":\"" + dl + "\"}");
        assertNotNull(p);
        assertEquals(AfPayload.MAX_DL_CHARS, p.dl.length());
    }

    @Test
    void dropsNonStringDeepLinkAndNonObjectMetadata() {
        AfPayload p = AfPayload.parse(
                "{\"v\":1,\"nid\":\"" + NID + "\",\"dl\":{\"x\":1},\"m\":\"text\"}");
        assertNotNull(p);
        assertNull(p.dl);
        assertNull(p.m);
    }

    @Test
    void dropsOversizedMetadataButKeepsEvent() throws Exception {
        StringBuilder big = new StringBuilder();
        while (big.length() <= AfPayload.MAX_M_CHARS) {
            big.append('y');
        }
        AfPayload p = AfPayload.parse(
                "{\"v\":1,\"nid\":\"" + NID + "\",\"m\":{\"big\":\"" + big + "\"}}");
        assertNotNull(p);
        assertNull(p.m);
    }

    @Test
    void pendingEventHasContractShape() throws Exception {
        AfPayload p = AfPayload.parse(
                "{\"v\":1,\"nid\":\"" + NID + "\",\"dl\":\"https://a.example/x\","
                        + "\"m\":{\"k\":\"v\"}}");
        JSONObject event = p.toPendingEvent(1_800_000_000_123L);
        assertEquals(NID, event.getString("nid"));
        assertEquals("push", event.getString("origin"));
        assertEquals("https://a.example/x", event.getString("dl"));
        assertEquals("v", event.getJSONObject("m").getString("k"));
        assertEquals("2027-01-15T08:00:00.123Z", event.getString("ts"));
    }

    @Test
    void pendingEventOmitsAbsentOptionalFields() throws Exception {
        JSONObject event = AfPayload.parse("{\"v\":1,\"nid\":\"" + NID + "\"}")
                .toPendingEvent(0L);
        assertFalse(event.has("dl"));
        assertFalse(event.has("m"));
        assertEquals("1970-01-01T00:00:00.000Z", event.getString("ts"));
    }

    @Test
    void appendPendingStartsQueueWhenEmpty() throws Exception {
        JSONObject event = AfPayload.parse("{\"v\":1,\"nid\":\"" + NID + "\"}")
                .toPendingEvent(0L);
        JSONArray queue = new JSONArray(AfPayload.appendPending(null, event));
        assertEquals(1, queue.length());
        assertEquals(NID, queue.getJSONObject(0).getString("nid"));
    }

    @Test
    void appendPendingSkipsDuplicateNid() throws Exception {
        JSONObject event = AfPayload.parse("{\"v\":1,\"nid\":\"" + NID + "\"}")
                .toPendingEvent(0L);
        String once = AfPayload.appendPending(null, event);
        String twice = AfPayload.appendPending(once, event);
        assertEquals(1, new JSONArray(twice).length());
    }

    @Test
    void appendPendingKeepsOrderAndDropsOldestAtCap() throws Exception {
        String queue = null;
        for (int i = 0; i < AfPayload.MAX_PENDING + 5; i++) {
            String nid = "n_aaaaaaaaaaaaaaaaaaa" + (char) ('a' + (i % 26))
                    + (char) ('a' + ((i / 26) % 26));
            JSONObject event = new JSONObject().put("nid", nid).put("origin", "push");
            queue = AfPayload.appendPending(queue, event);
        }
        JSONArray items = new JSONArray(queue);
        assertEquals(AfPayload.MAX_PENDING, items.length());
        // The first five were dropped, so the oldest kept is index 5.
        String expectedOldest = "n_aaaaaaaaaaaaaaaaaaa" + (char) ('a' + 5) + "a";
        assertEquals(expectedOldest, items.getJSONObject(0).getString("nid"));
    }

    @Test
    void parsePendingQueueIsEmptyForMissingOrCorruptQueue() throws Exception {
        assertEquals(0, AfPayload.parsePendingQueue(null).length());
        assertEquals(0, AfPayload.parsePendingQueue("not json").length());
    }

    @Test
    void parsePendingQueueKeepsOrder() throws Exception {
        String queue = AfPayload.appendPending(null, new JSONObject().put("nid", "n_a"));
        queue = AfPayload.appendPending(queue, new JSONObject().put("nid", "n_b"));
        JSONArray events = AfPayload.parsePendingQueue(queue);
        assertEquals(2, events.length());
        assertEquals("n_a", events.getJSONObject(0).getString("nid"));
        assertEquals("n_b", events.getJSONObject(1).getString("nid"));
    }

    @Test
    void appendPendingReplacesCorruptQueue() throws Exception {
        JSONObject event = AfPayload.parse("{\"v\":1,\"nid\":\"" + NID + "\"}")
                .toPendingEvent(0L);
        JSONArray queue = new JSONArray(AfPayload.appendPending("{not an array", event));
        assertEquals(1, queue.length());
    }
}
