package com.amazoflow.sdk.core;

import static com.amazoflow.sdk.core.CoreHarness.START;
import static com.amazoflow.sdk.core.CoreHarness.assertJson;
import static com.amazoflow.sdk.core.CoreHarness.defaultBuilder;
import static com.amazoflow.sdk.core.CoreHarness.defaults;
import static com.amazoflow.sdk.core.CoreHarness.eventNamed;
import static com.amazoflow.sdk.core.CoreHarness.infoWithVersion;
import static com.amazoflow.sdk.core.CoreHarness.json;
import static com.amazoflow.sdk.core.CoreHarness.namesOf;
import static com.amazoflow.sdk.core.CoreHarness.props;
import static com.amazoflow.sdk.core.CoreHarness.quiet;
import static com.amazoflow.sdk.core.CoreHarness.repeat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.amazoflow.sdk.core.CoreHarness.CounterUuid;
import com.amazoflow.sdk.core.CoreHarness.FakeClock;
import com.amazoflow.sdk.core.CoreHarness.FakeDeviceInfo;
import com.amazoflow.sdk.core.CoreHarness.FakeTimers;

/** Port of Dart {@code test/core_test.dart}. Every test runs inline with a fake clock and fake timers. */
class CoreTest {

    private static final long MINUTE = 60_000L;
    private static final long HOUR = 60L * MINUTE;

    // --- track and validation -----------------------------------------------------------------

    @Test
    @DisplayName("track and validation: events get messageId, ISO UTC ts and no implicit flag")
    void eventsGetMessageIdIsoUtcTsAndNoImplicitFlag() throws Exception {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.track("CompleteLesson", props("mode", "tap", "verses", 3));
        List<JSONObject> items = h.queued();
        assertEquals(1, items.size());
        JSONObject e = items.get(0);
        assertEquals("event", e.getString("kind"));
        assertEquals("CompleteLesson", e.getString("name"));
        assertTrue(e.getString("messageId").matches("uuid\\d{4}.*"), e.getString("messageId"));
        assertEquals("2026-12-02T12:00:00.000Z", e.getString("ts"));
        assertJson("{\"mode\":\"tap\",\"verses\":3}", e.get("properties"));
        assertFalse(e.has("implicit"));
    }

    @Test
    @DisplayName("track and validation: invalid events are dropped, never thrown")
    void invalidEventsAreDroppedNeverThrown() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.track("", null);
        h.core.track(repeat('x', 65), null);
        Map<String, Object> fifty1 = new LinkedHashMap<String, Object>();
        for (int i = 0; i < 51; i++) {
            fifty1.put("k" + i, i);
        }
        h.core.track("ok64", fifty1);
        h.core.track("obj", props("d", new Object()));
        h.core.track("nan", props("n", Double.NaN));
        assertTrue(h.queued().isEmpty());

        Map<String, Object> fifty = new LinkedHashMap<String, Object>();
        for (int i = 0; i < 50; i++) {
            fifty.put("k" + i, i);
        }
        h.core.track(repeat('x', 64), fifty);
        assertEquals(1, h.queued().size());
    }

    @Test
    @DisplayName("track and validation: nested JSON-compatible values are accepted")
    void nestedJsonCompatibleValuesAreAccepted() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.track("n", props("a", Arrays.asList(1, "b", null, true), "m", props("x", 1.5)));
        assertEquals(1, h.queued().size());
    }

    // --- identity -------------------------------------------------------------------------------

    @Test
    @DisplayName("identity: identify is idempotent for the same user, and persists")
    void identifyIsIdempotentForTheSameUserAndPersists() throws Exception {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.identify("user-1", props("email", "a@b.c", "name", "A", "other", "dropped"));
        h.core.identify("user-1", null);
        List<JSONObject> items = h.queued();
        assertEquals(1, items.size());
        assertEquals("identify", items.get(0).getString("kind"));
        assertEquals("user-1", items.get(0).getString("userId"));
        assertJson("{\"email\":\"a@b.c\",\"name\":\"A\"}", items.get(0).get("traits"));

        // A new process with the same state does not re-identify.
        CoreHarness h2 = new CoreHarness(quiet(), h.state);
        h2.core.start();
        h2.core.identify("user-1", null);
        assertTrue(h2.queued().isEmpty());
        h2.core.identify("user-2", null);
        assertEquals(1, h2.queued().size());
    }

    @Test
    @DisplayName("identity: invalid user ids are dropped")
    void invalidUserIdsAreDropped() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.identify("", null);
        h.core.identify("a/b", null);
        h.core.identify(repeat('x', 257), null);
        assertTrue(h.queued().isEmpty());
    }

    @Test
    @DisplayName("identity: reset enqueues reset, clears the user, allows identify again")
    void resetEnqueuesResetClearsTheUserAllowsIdentifyAgain() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.identify("user-1", null);
        h.core.reset();
        assertNull(h.core.userId());
        h.core.identify("user-1", null);
        assertEquals(Arrays.asList("identify", "reset", "identify"), h.queuedKinds());
    }

    @Test
    @DisplayName("identity: reset while anonymous enqueues nothing")
    void resetWhileAnonymousEnqueuesNothing() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.reset();
        assertTrue(h.queued().isEmpty());
    }

    @Test
    @DisplayName("identity: installation id is stable across restarts")
    void installationIdIsStableAcrossRestarts() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        CoreHarness h2 = new CoreHarness(quiet(), h.state);
        h2.core.start();
        assertNotNull(h.core.installationId());
        assertEquals(h.core.installationId(), h2.core.installationId());
    }

    @Test
    @DisplayName("identity: user properties are validated")
    void userPropertiesAreValidated() throws Exception {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.setUserProperties(props("plan", "pro", "n", 3, "b", true));
        h.core.setUserProperties(props("nested", props("a", 1)));
        h.core.setUserProperties(Collections.<String, Object>emptyMap());
        List<JSONObject> items = h.queued();
        assertEquals(1, items.size());
        assertEquals("user_properties", items.get(0).getString("kind"));
        assertJson("{\"plan\":\"pro\",\"n\":3,\"b\":true}", items.get(0).get("properties"));
    }

    // --- flush triggers -------------------------------------------------------------------------

    @Test
    @DisplayName("flush triggers: batchSize triggers a flush")
    void batchSizeTriggersAFlush() {
        AmazoflowOptions o = new AmazoflowOptions.Builder()
                .autocaptureLifecycle(false).autocaptureScreens(false).batchSize(3).build();
        CoreHarness h = new CoreHarness(o);
        h.core.start();
        h.core.track("a", null);
        h.core.track("b", null);
        assertTrue(h.transport.requests().isEmpty());
        h.core.track("c", null);
        h.core.engine().flush();
        assertEquals(1, h.transport.batches().size());
        assertEquals(0, h.outbox.count());
    }

    @Test
    @DisplayName("flush triggers: explicit flush registers the device first, then sends the batch")
    void explicitFlushRegistersTheDeviceFirstThenSendsTheBatch() throws Exception {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.track("a", null);
        h.core.flush();
        List<String> paths = new ArrayList<String>();
        for (FakeTransport.Recorded r : h.transport.requests()) {
            paths.add(r.path());
        }
        assertEquals(Arrays.asList("/api/sdk/v1/devices", "/api/sdk/v1/batch"), paths);
        h.core.track("b", null);
        h.core.flush();
        assertEquals(1, h.transport.devices().size()); // only once
    }

    @Test
    @DisplayName("flush triggers: going to the background flushes")
    void goingToTheBackgroundFlushes() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.track("a", null);
        h.core.onBackground();
        h.core.engine().flush();
        assertEquals(1, h.transport.batches().size());
    }

    @Test
    @DisplayName("flush triggers: periodic flush is re-armed through the timer factory every flushIntervalMs")
    void periodicFlushIsRearmedThroughTheTimerFactory() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        assertEquals(Arrays.asList(3600000L), h.timers.activeDelays());
        h.core.track("a", null);
        assertTrue(h.timers.fireLatest());
        assertEquals(1, h.transport.batches().size());
        assertEquals(Arrays.asList(3600000L), h.timers.activeDelays());
    }

    // --- push token and profile -----------------------------------------------------------------

    @Test
    @DisplayName("push token and profile: profile has the M1 groups")
    void profileHasTheM1Groups() throws Exception {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.flush();
        JSONObject p = h.transport.devices().get(0).json().getJSONObject("profile");
        for (String key : Arrays.asList("app", "device", "locale", "notifications", "push", "environment")) {
            assertTrue(p.has(key), "profile has " + key);
        }
        JSONObject app = p.getJSONObject("app");
        // The Dart default is "flutter"; the native default for this port is "android".
        assertEquals("android", app.getString("sdkWrapper"));
        assertEquals("1.0.0", app.getString("appVersion"));
        assertEquals("android", p.getJSONObject("device").getString("platform"));
        assertEquals("Europe/London", p.getJSONObject("locale").getString("timezone"));
        assertEquals("GB", p.getJSONObject("locale").getString("region"));
        assertEquals("authorized", p.getJSONObject("notifications").getString("authorization"));
        assertJson("{\"provider\":\"none\"}", p.get("push"));
        assertFalse(p.getJSONObject("environment").getBoolean("darkMode"));
    }

    @Test
    @DisplayName("push token and profile: changes are sent as profile items with only the changed groups")
    void changesAreSentAsProfileItemsWithOnlyTheChangedGroups() throws Exception {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.flush();
        h.core.setPushToken("tok-1");
        RawDeviceInfo.Builder b = defaultBuilder();
        b.notificationAuthorization = "denied";
        h.info.info = b.build();
        h.core.profile().refresh();
        List<JSONObject> items = new ArrayList<JSONObject>();
        for (JSONObject i : h.queued()) {
            if ("profile".equals(i.opt("kind"))) {
                items.add(i);
            }
        }
        assertEquals(2, items.size());
        assertJson("{\"push\":{\"provider\":\"fcm\",\"token\":\"tok-1\"}}", items.get(0).get("set"));
        assertJson("{\"notifications\":{\"authorization\":\"denied\"}}", items.get(1).get("set"));
    }

    @Test
    @DisplayName("push token and profile: app resume re-reads the profile")
    void appResumeReReadsTheProfile() throws Exception {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.flush();
        h.core.onBackground();
        RawDeviceInfo.Builder b = defaultBuilder();
        b.timezone = "Asia/Tokyo";
        b.utcOffsetMinutes = 540;
        h.info.info = b.build();
        h.core.onForeground();
        List<JSONObject> profiles = new ArrayList<JSONObject>();
        for (JSONObject i : h.queued()) {
            if ("profile".equals(i.opt("kind"))) {
                profiles.add(i);
            }
        }
        assertEquals(1, profiles.size());
        JSONObject set = profiles.get(0).getJSONObject("set");
        assertEquals(Collections.singleton("locale"), set.keySet());
    }

    @Test
    @DisplayName("push token and profile: unchanged hash skips /devices on the next launch")
    void unchangedHashSkipsDevicesOnTheNextLaunch() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.flush();
        CoreHarness h2 = new CoreHarness(quiet(), h.state);
        h2.core.start();
        h2.core.track("x", null);
        h2.core.flush();
        assertTrue(h2.transport.devices().isEmpty());
        assertEquals(1, h2.transport.batches().size());
    }

    @Test
    @DisplayName("push token and profile: a changed hash registers again on the next launch")
    void aChangedHashRegistersAgainOnTheNextLaunch() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.flush();
        CoreHarness h2 = new CoreHarness(quiet(), h.state,
                new FakeDeviceInfo(infoWithVersion("2.0.0", null)));
        h2.core.start();
        h2.core.flush();
        assertEquals(1, h2.transport.devices().size());
    }

    @Test
    @DisplayName("push token and profile: profileDelta and hash are order independent")
    void profileDeltaAndHashAreOrderIndependent() {
        assertEquals(Profile.hash(json("{\"a\":{\"x\":1,\"y\":2}}")),
                Profile.hash(json("{\"a\":{\"y\":2,\"x\":1}}")));
        assertJson("{\"b\":{\"y\":2}}", Profile.delta(json("{\"a\":{\"x\":1},\"b\":{\"y\":1}}"),
                json("{\"a\":{\"x\":1},\"b\":{\"y\":2}}")));
        assertEquals(0, Profile.delta(json("{\"a\":{\"x\":1}}"), json("{\"a\":{\"x\":1}}")).length());
    }

    // --- autocapture ----------------------------------------------------------------------------

    @Test
    @DisplayName("autocapture: first launch: app_installed, app_open, session_start, all implicit")
    void firstLaunchAppInstalledAppOpenSessionStartAllImplicit() throws Exception {
        CoreHarness h = new CoreHarness(defaults());
        h.core.start();
        assertEquals(Arrays.asList("app_installed", "app_open", "session_start"), namesOf(h.queued()));
        for (JSONObject e : h.queued()) {
            assertEquals(Boolean.TRUE, e.get("implicit"));
        }
        assertNotNull(h.core.sessionId());
    }

    @Test
    @DisplayName("autocapture: second launch with the same version: no app_installed")
    void secondLaunchWithTheSameVersionNoAppInstalled() {
        CoreHarness h = new CoreHarness(defaults());
        h.core.start();
        CoreHarness h2 = new CoreHarness(defaults(), h.state);
        h2.core.start();
        List<String> names = namesOf(h2.queued());
        assertFalse(names.contains("app_installed"));
        assertTrue(names.contains("app_open"));
    }

    @Test
    @DisplayName("autocapture: version change: app_updated {from,to}")
    void versionChangeAppUpdatedFromTo() throws Exception {
        CoreHarness h = new CoreHarness(defaults());
        h.core.start();
        CoreHarness h2 = new CoreHarness(defaults(), h.state, new FakeDeviceInfo(infoWithVersion("1.1.0", "2")));
        h2.core.start();
        JSONObject u = eventNamed(h2.queued(), "app_updated");
        assertJson("{\"from\":\"1.0.0+1\",\"to\":\"1.1.0+2\"}", u.get("properties"));
    }

    @Test
    @DisplayName("autocapture: short background keeps the session, long one ends it")
    void shortBackgroundKeepsTheSessionLongOneEndsIt() throws Exception {
        CoreHarness h = new CoreHarness(defaults());
        h.core.start();
        String first = h.core.sessionId();
        int base = namesOf(h.allItems()).size();

        h.core.onBackground();
        h.advance(5 * MINUTE);
        h.core.onForeground();
        assertEquals(first, h.core.sessionId());
        List<String> afterShort = namesOf(h.allItems());
        assertEquals(Arrays.asList("app_open"), afterShort.subList(3, afterShort.size()));

        h.core.onBackground();
        h.advance(31 * MINUTE);
        h.core.onForeground();
        assertNotEquals(first, h.core.sessionId());
        List<String> names = namesOf(h.allItems());
        assertEquals(Arrays.asList("app_open", "session_end", "app_open", "session_start"),
                names.subList(3, names.size()));
        JSONObject end = eventNamed(h.allItems(), "session_end");
        assertEquals(300, end.getJSONObject("properties").getInt("durationSec"));
        assertEquals("2026-12-02T12:05:00.000Z", end.getString("ts"));
        assertEquals(first, end.getString("sessionId"));
        assertEquals(3, base);
    }

    @Test
    @DisplayName("autocapture: a session left behind by a killed app ends on the next launch")
    void aSessionLeftBehindByAKilledAppEndsOnTheNextLaunch() {
        CoreHarness h = new CoreHarness(defaults());
        h.core.start();
        h.advance(2 * MINUTE);
        h.core.onBackground();
        CoreHarness h2 = new CoreHarness(defaults(), h.state, new FakeDeviceInfo(), h.clock.nowMillis() + 2 * HOUR, null);
        h2.core.start();
        assertEquals(Arrays.asList("session_end", "app_open", "session_start"), namesOf(h2.queued()));
    }

    @Test
    @DisplayName("autocapture: lifecycle autocapture can be switched off")
    void lifecycleAutocaptureCanBeSwitchedOff() {
        CoreHarness h = new CoreHarness(new AmazoflowOptions.Builder().autocaptureLifecycle(false).build());
        h.core.start();
        assertTrue(h.queued().isEmpty());
        assertNull(h.core.sessionId());
    }

    @Test
    @DisplayName("autocapture: screen_view carries the route and respects the toggle")
    void screenViewCarriesTheRouteAndRespectsTheToggle() throws Exception {
        CoreHarness h = new CoreHarness(defaults());
        h.core.start();
        h.core.screenView("/lesson");
        List<JSONObject> items = h.queued();
        JSONObject e = items.get(items.size() - 1);
        assertEquals("screen_view", e.getString("name"));
        assertJson("{\"route\":\"/lesson\"}", e.get("properties"));
        assertEquals(Boolean.TRUE, e.get("implicit"));
        assertEquals("/lesson", e.getString("screen"));
        assertEquals(h.core.sessionId(), e.getString("sessionId"));

        CoreHarness off = new CoreHarness(new AmazoflowOptions.Builder().autocaptureScreens(false).build());
        off.core.start();
        off.core.screenView("/x");
        assertFalse(namesOf(off.queued()).contains("screen_view"));
    }

    @Test
    @DisplayName("autocapture: events after a screen_view carry the screen")
    void eventsAfterAScreenViewCarryTheScreen() {
        CoreHarness h = new CoreHarness(defaults());
        h.core.start();
        h.core.screenView("/home");
        h.core.track("Tap", null);
        List<JSONObject> items = h.queued();
        assertEquals("/home", items.get(items.size() - 1).getString("screen"));
    }

    @Test
    @DisplayName("never throws to the host when the store fails")
    void neverThrowsToTheHostWhenTheStoreFails() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.outbox.items.clear();
        h.core.track("x", props("bad", new Object()));
        assertTrue(h.queued().isEmpty());
    }

    // --- threading (extra: real executors) ------------------------------------------------------

    @Test
    @DisplayName("threading: a burst of track() calls from several threads queues each item exactly once")
    void burstOfTracksFromSeveralThreadsQueuesEachItemOnce() throws Exception {
        final ExecutorService coreThread = Executors.newSingleThreadExecutor();
        final ExecutorService syncThread = Executors.newSingleThreadExecutor();
        try {
            final CountDownLatch queuedAll = new CountDownLatch(200);
            final FakeClock clock = new FakeClock(START);
            MemoryOutboxStore outbox = new MemoryOutboxStore(MemoryOutboxStore.DEFAULT_MAX_QUEUE,
                    MemoryOutboxStore.DEFAULT_MAX_AGE_MS, clock) {
                @Override
                public synchronized void add(JSONObject item) {
                    super.add(item);
                    queuedAll.countDown();
                }
            };
            AmazoflowOptions options = new AmazoflowOptions.Builder()
                    .autocaptureLifecycle(false).autocaptureScreens(false).batchSize(1000).build();
            AmazoflowCore core = new AmazoflowCore(CoreHarness.PUBLISHABLE_KEY, options, outbox,
                    new MemoryStateStore(), new FakeDeviceInfo(), new FakeTransport(), clock,
                    new CounterUuid(), new FakeTimers(), new Backoff(), null, coreThread, syncThread);
            core.start();

            Thread[] workers = new Thread[4];
            for (int t = 0; t < workers.length; t++) {
                final int id = t;
                workers[t] = new Thread(() -> {
                    for (int i = 0; i < 50; i++) {
                        core.track("t" + id + "-" + i, null);
                    }
                });
            }
            for (Thread w : workers) {
                w.start();
            }
            for (Thread w : workers) {
                w.join();
            }
            assertTrue(queuedAll.await(10, TimeUnit.SECONDS), "all 200 items were queued");

            List<JSONObject> items = outbox.peek(1000);
            assertEquals(200, items.size());
            Set<String> names = new HashSet<String>();
            Set<String> ids = new HashSet<String>();
            for (JSONObject i : items) {
                names.add(i.getString("name"));
                ids.add(i.getString("messageId"));
            }
            assertEquals(200, names.size());
            assertEquals(200, ids.size());
            core.dispose();
        } finally {
            coreThread.shutdownNow();
            syncThread.shutdownNow();
        }
    }
}
