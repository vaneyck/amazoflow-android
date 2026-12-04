package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.List;

class NativePendingEventSourceTest {
    private static final String NID_A = "n_tnji6ah25mqmngb45ept";
    private static final String NID_B = "n_abcdefghijklmnopqrst";

    @Test
    void drainReturnsEventsOldestFirstAndClearsTheStore() throws Exception {
        PendingStoreTest.MemoryKv kv = new PendingStoreTest.MemoryKv();
        PendingStore store = new PendingStore(kv);
        store.add(new JSONObject().put("nid", NID_A));
        store.add(new JSONObject().put("nid", NID_B));
        NativePendingEventSource source = new NativePendingEventSource(store);

        List<JSONObject> events = source.drainPendingEvents();
        assertEquals(2, events.size());
        assertEquals(NID_A, events.get(0).getString("nid"));
        assertEquals(NID_B, events.get(1).getString("nid"));
        assertTrue(source.drainPendingEvents().isEmpty());
    }

    @Test
    void emptyStoreGivesEmptyList() {
        NativePendingEventSource source = new NativePendingEventSource(
                new PendingStore(new PendingStoreTest.MemoryKv()));
        assertTrue(source.drainPendingEvents().isEmpty());
    }

    @Test
    void corruptQueueGivesEmptyList() {
        PendingStoreTest.MemoryKv kv = new PendingStoreTest.MemoryKv();
        kv.putString(AfPayload.PENDING_KEY, "{not an array");
        List<JSONObject> events =
                new NativePendingEventSource(new PendingStore(kv)).drainPendingEvents();
        assertNotNull(events);
        assertTrue(events.isEmpty());
    }

    @Test
    void entriesThatAreNotObjectsAreSkipped() {
        PendingStoreTest.MemoryKv kv = new PendingStoreTest.MemoryKv();
        kv.putString(AfPayload.PENDING_KEY, "[{\"nid\":\"" + NID_A + "\"},\"junk\",3,null]");
        List<JSONObject> events =
                new NativePendingEventSource(new PendingStore(kv)).drainPendingEvents();
        assertEquals(1, events.size());
        assertEquals(NID_A, events.get(0).optString("nid"));
    }

    @Test
    void failingStoreGivesEmptyListAndNeverThrows() {
        KeyValueStore broken = new KeyValueStore() {
            @Override
            public String getString(String key) {
                throw new IllegalStateException("disk gone");
            }

            @Override
            public void putString(String key, String value) {
                throw new IllegalStateException("disk gone");
            }

            @Override
            public void remove(String key) {
                throw new IllegalStateException("disk gone");
            }
        };
        List<JSONObject> events =
                new NativePendingEventSource(new PendingStore(broken)).drainPendingEvents();
        assertTrue(events.isEmpty());
    }

    @Test
    void drainedEventsParseAsIosShape() throws Exception {
        PendingStoreTest.MemoryKv kv = new PendingStoreTest.MemoryKv();
        PendingStore store = new PendingStore(kv);
        store.add(new JSONObject().put("type", "action_tapped").put("nid", NID_A)
                .put("at", 1796212800000L).put("actionId", "reply"));
        List<JSONObject> events =
                new NativePendingEventSource(store).drainPendingEvents();

        PendingEvent parsed = PendingEventParser.parse(events.get(0), 0L);
        assertNotNull(parsed);
        assertEquals("reply", parsed.actionId);
        assertTrue(parsed.isOpen());
        assertNull(parsed.toOpen().metadata);
    }
}
