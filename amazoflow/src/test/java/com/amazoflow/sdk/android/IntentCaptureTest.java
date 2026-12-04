package com.amazoflow.sdk.android;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.amazoflow.sdk.core.KeyValueStore;
import com.amazoflow.sdk.core.NativePendingEventSource;
import com.amazoflow.sdk.core.PendingStore;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** Payload capture into the pending queue, and the drain that reads it back. No Android framework needed. */
class IntentCaptureTest {

    private static final String NID = "n_abcdefghijklmnopqrst";
    /** 2026-12-02T12:00:00.000Z. */
    private static final long NOW = 1796212800000L;
    private static final String VALID =
            "{\"v\":1,\"nid\":\"" + NID + "\",\"dl\":\"app://orders/42\",\"m\":{\"campaign\":\"autumn\"}}";

    /** In-memory stand-in for SharedPreferences. */
    static final class MapStore implements KeyValueStore {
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

    @Test
    void validPayloadIsQueuedAndDrainedAsAnOpenedEvent() throws Exception {
        MapStore kv = new MapStore();
        PendingStore store = new PendingStore(kv);

        assertTrue(IntentCapture.captureRaw(VALID, store, NOW));

        List<JSONObject> events = new NativePendingEventSource(store).drainPendingEvents();
        assertEquals(1, events.size());
        JSONObject event = events.get(0);
        assertEquals(NID, event.getString("nid"));
        assertEquals("push", event.getString("origin"));
        assertEquals("app://orders/42", event.getString("dl"));
        assertEquals("2026-12-02T12:00:00.000Z", event.getString("ts"));
        assertEquals("autumn", event.getJSONObject("m").getString("campaign"));
    }

    @Test
    void drainClearsTheQueueSoAnEventIsHandedOutOnce() {
        PendingStore store = new PendingStore(new MapStore());
        IntentCapture.captureRaw(VALID, store, NOW);
        NativePendingEventSource source = new NativePendingEventSource(store);
        assertEquals(1, source.drainPendingEvents().size());
        assertTrue(source.drainPendingEvents().isEmpty());
    }

    @Test
    void theSameNotificationCapturedTwiceIsQueuedOnce() {
        PendingStore store = new PendingStore(new MapStore());
        IntentCapture.captureRaw(VALID, store, NOW);
        IntentCapture.captureRaw(VALID, store, NOW + 1000);
        assertEquals(1, new NativePendingEventSource(store).drainPendingEvents().size());
    }

    @Test
    void unusablePayloadsAreRejected() {
        PendingStore store = new PendingStore(new MapStore());
        assertFalse(IntentCapture.captureRaw(null, store, NOW));
        assertFalse(IntentCapture.captureRaw("", store, NOW));
        assertFalse(IntentCapture.captureRaw("{not json", store, NOW));
        assertFalse(IntentCapture.captureRaw("{\"v\":2,\"nid\":\"" + NID + "\"}", store, NOW));
        assertFalse(IntentCapture.captureRaw("{\"v\":1,\"nid\":\"bad\"}", store, NOW));
        assertTrue(new NativePendingEventSource(store).drainPendingEvents().isEmpty());
    }

    @Test
    void nullIntentAndNullStoreAreSafe() {
        assertFalse(IntentCapture.capture(null, new PendingStore(new MapStore()), NOW));
        assertFalse(IntentCapture.capture(null, null, NOW));
    }
}
