package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** Behaviour tests for {@link ProfileTracker}, with fakes for the API, the device and the sinks. */
class ProfileTrackerTest {

    /** Scriptable {@link SyncApi}: answers the scripted statuses in order, then OK. */
    static final class FakeApi implements SyncApi {
        final List<SendStatus> script = new ArrayList<SendStatus>();
        final List<JSONObject> registered = new ArrayList<JSONObject>();

        @Override
        public SendResult registerDevice(JSONObject profile) {
            registered.add(profile);
            SendStatus status = script.isEmpty() ? SendStatus.OK : script.remove(0);
            return SendResult.of(status);
        }

        @Override
        public SendResult sendBatch(List<JSONObject> items) {
            throw new IllegalStateException("not used by the tracker");
        }
    }

    /** Device whose facts the test can change between reads. */
    static final class FakeDevice implements DeviceInfoSource {
        RawDeviceInfo info;
        int reads;

        FakeDevice(RawDeviceInfo info) {
            this.info = info;
        }

        @Override
        public RawDeviceInfo read() {
            reads++;
            return info;
        }
    }

    /** Records the sinks. */
    static final class Sinks implements ProfileTracker.DeltaSink, ProfileTracker.PersistSink {
        final List<JSONObject> deltas = new ArrayList<JSONObject>();
        final List<JSONObject> persisted = new ArrayList<JSONObject>();
        final List<String> persistedHashes = new ArrayList<String>();

        @Override
        public void enqueue(JSONObject delta) {
            deltas.add(delta);
        }

        @Override
        public void persist(JSONObject profile, String hash) {
            persisted.add(profile);
            persistedHashes.add(hash);
        }
    }

    private static RawDeviceInfo raw(String notificationAuthorization) {
        RawDeviceInfo.Builder b = new RawDeviceInfo.Builder();
        b.appId = "com.example.app";
        b.appVersion = "1.0.0";
        b.appBuild = "1";
        b.platform = "android";
        b.osVersion = "14";
        b.manufacturer = "Google";
        b.model = "Pixel";
        b.timezone = "Europe/London";
        b.utcOffsetMinutes = 0;
        b.locales = Arrays.asList("en-GB");
        b.notificationAuthorization = notificationAuthorization;
        b.darkMode = Boolean.FALSE;
        b.textScale = 1.0;
        return b.build();
    }

    private static ProfileTracker tracker(FakeDevice device, JSONObject initialSent, String initialHash,
                                          FakeApi api, Sinks sinks) {
        return new ProfileTracker(
                new ProfileCollector(device, "android", null),
                initialSent, initialHash, api, sinks, sinks, null, null, null);
    }

    @Test
    void ensureRegisteredSendsDevicesOnce() {
        FakeDevice device = new FakeDevice(raw("authorized"));
        FakeApi api = new FakeApi();
        Sinks sinks = new Sinks();
        ProfileTracker t = tracker(device, null, null, api, sinks);

        assertFalse(t.isRegistered());
        assertEquals(SendStatus.OK, t.ensureRegistered().status);
        assertEquals(SendStatus.OK, t.ensureRegistered().status);

        assertEquals(1, api.registered.size());
        assertTrue(t.isRegistered());
        assertNotNull(t.getLastSent());
        assertEquals(1, sinks.persisted.size());
        assertEquals(Profile.hash(api.registered.get(0)), sinks.persistedHashes.get(0));
    }

    @Test
    void unchangedHashSkipsRegistration() {
        JSONObject previous = new ProfileCollector(new FakeDevice(raw("authorized")), "android", null)
                .collect(null, null);
        FakeApi api = new FakeApi();
        Sinks sinks = new Sinks();
        ProfileTracker t = tracker(new FakeDevice(raw("authorized")), previous,
                Profile.hash(previous), api, sinks);

        assertEquals(SendStatus.OK, t.ensureRegistered().status);

        assertTrue(api.registered.isEmpty());
        assertTrue(t.isRegistered());
        assertTrue(sinks.persisted.isEmpty());
    }

    @Test
    void changedHashRegistersAgain() {
        JSONObject previous = new ProfileCollector(new FakeDevice(raw("authorized")), "android", null)
                .collect(null, null);
        FakeApi api = new FakeApi();
        Sinks sinks = new Sinks();
        ProfileTracker t = tracker(new FakeDevice(raw("denied")), previous,
                Profile.hash(previous), api, sinks);

        assertEquals(SendStatus.OK, t.ensureRegistered().status);

        assertEquals(1, api.registered.size());
        assertEquals("denied",
                api.registered.get(0).getJSONObject("notifications").getString("authorization"));
        assertTrue(t.isRegistered());
        assertEquals(1, sinks.persisted.size());
    }

    @Test
    void badRequestContinuesAsRegistered() {
        FakeApi api = new FakeApi();
        api.script.add(SendStatus.BAD_REQUEST);
        Sinks sinks = new Sinks();
        ProfileTracker t = tracker(new FakeDevice(raw("authorized")), null, null, api, sinks);

        assertEquals(SendStatus.BAD_REQUEST, t.ensureRegistered().status);

        assertTrue(t.isRegistered());
        assertNotNull(t.getLastSent());
        assertEquals(1, sinks.persisted.size());

        assertEquals(SendStatus.OK, t.ensureRegistered().status);
        assertEquals(1, api.registered.size());
    }

    @Test
    void failuresLeaveTheTrackerUnregisteredAndRetry() {
        SendStatus[] failures = {SendStatus.RETRY, SendStatus.UNAUTHORIZED, SendStatus.TOO_LARGE};
        for (SendStatus failure : failures) {
            FakeApi api = new FakeApi();
            api.script.add(failure);
            Sinks sinks = new Sinks();
            ProfileTracker t = tracker(new FakeDevice(raw("authorized")), null, null, api, sinks);

            assertEquals(failure, t.ensureRegistered().status);
            assertFalse(t.isRegistered());
            assertNull(t.getLastSent());
            assertTrue(sinks.persisted.isEmpty());

            assertEquals(SendStatus.OK, t.ensureRegistered().status);
            assertEquals(2, api.registered.size());
            assertTrue(t.isRegistered());
        }
    }

    @Test
    void refreshDoesNothingBeforeRegistration() {
        FakeDevice device = new FakeDevice(raw("authorized"));
        Sinks sinks = new Sinks();
        ProfileTracker t = tracker(device, null, null, new FakeApi(), sinks);

        t.setPushToken("tok-1");
        t.refresh();

        assertTrue(sinks.deltas.isEmpty());
        assertTrue(sinks.persisted.isEmpty());
        assertEquals(0, device.reads);
    }

    @Test
    void refreshSendsOnlyChangedGroupsAndPersists() throws Exception {
        FakeDevice device = new FakeDevice(raw("authorized"));
        FakeApi api = new FakeApi();
        Sinks sinks = new Sinks();
        ProfileTracker t = tracker(device, null, null, api, sinks);
        assertEquals(SendStatus.OK, t.ensureRegistered().status);

        t.setPushToken("tok-1");
        device.info = raw("denied");
        t.refresh();

        assertEquals(1, sinks.deltas.size());
        JSONObject delta = sinks.deltas.get(0);
        assertEquals(2, delta.length());
        assertEquals("{\"provider\":\"fcm\",\"token\":\"tok-1\"}",
                Profile.canonicalJson(delta.getJSONObject("push")));
        assertEquals("{\"authorization\":\"denied\"}",
                Profile.canonicalJson(delta.getJSONObject("notifications")));

        assertEquals(2, sinks.persisted.size());
        JSONObject current = t.getLastSent();
        assertSame(current, sinks.persisted.get(1));
        assertEquals(Profile.hash(current), sinks.persistedHashes.get(1));

        // Nothing changed since: no further delta, no further persist.
        t.refresh();
        assertEquals(1, sinks.deltas.size());
        assertEquals(2, sinks.persisted.size());
    }

    @Test
    void setPushTokenAndFirstOpenAtAreUsedByTheNextProfile() {
        FakeDevice device = new FakeDevice(raw("authorized"));
        FakeApi api = new FakeApi();
        ProfileTracker t = tracker(device, null, null, api, new Sinks());

        t.setPushToken("tok-9");
        t.setFirstOpenAt("2026-12-02T12:00:00.000Z");
        assertEquals("tok-9", t.getPushToken());
        t.ensureRegistered();

        JSONObject sent = api.registered.get(0);
        assertEquals("fcm", sent.getJSONObject("push").getString("provider"));
        assertEquals("2026-12-02T12:00:00.000Z", sent.getJSONObject("app").getString("firstOpenAt"));
    }
}
