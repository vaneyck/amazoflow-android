package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

class PendingStoreTest {
    private static final String NID_A = "n_tnji6ah25mqmngb45ept";
    private static final String NID_B = "n_abcdefghijklmnopqrst";

    /** In-memory KeyValueStore with synchronous (commit) semantics. */
    static final class MemoryKv implements KeyValueStore {
        final Map<String, String> values = new HashMap<String, String>();

        @Override
        public String getString(String key) {
            return values.get(key);
        }

        @Override
        public void putString(String key, String value) {
            values.put(key, value);
        }

        @Override
        public void remove(String key) {
            values.remove(key);
        }
    }

    private static JSONObject event(String nid) throws Exception {
        return new JSONObject().put("nid", nid).put("origin", "push");
    }

    @Test
    void addThenDrainReturnsOldestFirstAndClears() throws Exception {
        MemoryKv kv = new MemoryKv();
        PendingStore store = new PendingStore(kv);
        store.add(event(NID_A));
        store.add(event(NID_B));

        JSONArray drained = store.drain();
        assertEquals(2, drained.length());
        assertEquals(NID_A, drained.getJSONObject(0).getString("nid"));
        assertEquals(NID_B, drained.getJSONObject(1).getString("nid"));
        assertFalse(kv.values.containsKey(AfPayload.PENDING_KEY));
        assertEquals(0, store.drain().length());
    }

    @Test
    void addWritesSynchronouslyUnderThePendingKey() throws Exception {
        MemoryKv kv = new MemoryKv();
        new PendingStore(kv).add(event(NID_A));
        String stored = kv.values.get(AfPayload.PENDING_KEY);
        assertTrue(stored != null && stored.contains(NID_A));
    }

    @Test
    void addSkipsDuplicateNid() throws Exception {
        PendingStore store = new PendingStore(new MemoryKv());
        store.add(event(NID_A));
        store.add(event(NID_A));
        assertEquals(1, store.drain().length());
    }

    @Test
    void addIgnoresNullEvent() throws Exception {
        MemoryKv kv = new MemoryKv();
        new PendingStore(kv).add(null);
        assertNull(kv.values.get(AfPayload.PENDING_KEY));
    }

    @Test
    void capKeepsNewestHundredAndDropsOldest() throws Exception {
        PendingStore store = new PendingStore(new MemoryKv());
        for (int i = 0; i < AfPayload.MAX_PENDING + 5; i++) {
            String nid = "n_aaaaaaaaaaaaaaaaaaa" + (char) ('a' + (i % 26))
                    + (char) ('a' + ((i / 26) % 26));
            store.add(event(nid));
        }
        JSONArray drained = store.drain();
        assertEquals(AfPayload.MAX_PENDING, drained.length());
        // The first five were dropped, so the oldest kept is index 5.
        String expectedOldest = "n_aaaaaaaaaaaaaaaaaaa" + (char) ('a' + 5) + "a";
        assertEquals(expectedOldest, drained.getJSONObject(0).getString("nid"));
    }

    @Test
    void corruptQueueIsDroppedByDrain() throws Exception {
        MemoryKv kv = new MemoryKv();
        kv.putString(AfPayload.PENDING_KEY, "{not an array");
        PendingStore store = new PendingStore(kv);

        assertEquals(0, store.drain().length());
        assertFalse(kv.values.containsKey(AfPayload.PENDING_KEY));
    }

    @Test
    void corruptQueueIsReplacedByAdd() throws Exception {
        MemoryKv kv = new MemoryKv();
        kv.putString(AfPayload.PENDING_KEY, "{not an array");
        PendingStore store = new PendingStore(kv);

        store.add(event(NID_A));
        JSONArray drained = store.drain();
        assertEquals(1, drained.length());
        assertEquals(NID_A, drained.getJSONObject(0).getString("nid"));
    }

    @Test
    void drainOnEmptyStoreIsEmpty() {
        assertEquals(0, new PendingStore(new MemoryKv()).drain().length());
    }
}
