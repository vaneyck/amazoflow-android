package com.amazoflow.sdk.core;

import static com.amazoflow.sdk.core.CoreHarness.START;
import static com.amazoflow.sdk.core.CoreHarness.androidEvent;
import static com.amazoflow.sdk.core.CoreHarness.assertJson;
import static com.amazoflow.sdk.core.CoreHarness.iosEvent;
import static com.amazoflow.sdk.core.CoreHarness.json;
import static com.amazoflow.sdk.core.CoreHarness.props;
import static com.amazoflow.sdk.core.CoreHarness.quiet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.amazoflow.sdk.core.CoreHarness.FakeDeviceInfo;
import com.amazoflow.sdk.core.CoreHarness.FakePendingEvents;

/**
 * Port of the core-dependent tests in Dart {@code test/notifications_test.dart}. The MethodChannel group and the
 * parser-only test are not ported here (platform glue and the parser have their own tests).
 */
class CoreNotificationTest {

    static final String NID = CoreHarness.NID;
    static final String NID2 = CoreHarness.NID2;
    /** The default iOS time, 2026-12-02T12:00:00Z in epoch ms. */
    private static final long AT = 1796212800000L;

    /** Receives a runtime callback result. */
    static final class Got implements AmazoflowRuntime.Callback<NotificationOpen> {
        boolean called;
        NotificationOpen value;

        @Override
        public void onResult(NotificationOpen v) {
            called = true;
            value = v;
        }
    }

    /**
     * Receipts the server received plus the ones still queued. A drain triggers a flush, so a receipt may already
     * be sent.
     */
    static List<JSONObject> receipts(CoreHarness h) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        for (JSONObject i : h.allItems()) {
            if ("receipt".equals(i.opt("kind"))) {
                out.add(i);
            }
        }
        return out;
    }

    static String idFor(AmazoflowCore core, String nid, String type, String actionId) {
        return UuidUtil.receiptMessageId(nid, core.installationId(), type, actionId);
    }

    /** Runtime initialised with the harness core, with lifecycle and screen capture off. */
    static void init(AmazoflowRuntime rt, final CoreHarness h, boolean enabled) {
        rt.initialize(CoreHarness.PUBLISHABLE_KEY,
                new AmazoflowOptions.Builder().enabled(enabled).autocaptureLifecycle(false)
                        .autocaptureScreens(false).build(),
                (key, options) -> h.core);
    }

    // --- core drain -----------------------------------------------------------------------------

    @Test
    @DisplayName("core drain: start drains: receipt is queued, open is emitted and is the launch open")
    void startDrainsReceiptQueuedOpenEmittedAndIsTheLaunchOpen() {
        FakePendingEvents pending = new FakePendingEvents();
        pending.store.add(androidEvent(NID, "2026-12-02T11:59:00.000Z", "https://x.test/a", null));
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        final List<NotificationOpen> opens = new ArrayList<NotificationOpen>();
        h.core.addOpenedListener(o -> opens.add(o));

        h.core.start();

        assertTrue(pending.store.isEmpty());
        List<JSONObject> rs = receipts(h);
        assertEquals(1, rs.size());
        JSONObject r = rs.get(0);
        assertEquals(idFor(h.core, NID, "opened", null), r.getString("messageId"));
        assertEquals("receipt", r.getString("kind"));
        assertEquals("opened", r.getString("type"));
        assertEquals("push", r.getString("origin"));
        assertEquals(NID, r.getString("nid"));
        assertEquals("2026-12-02T11:59:00.000Z", r.getString("ts"));
        assertFalse(r.has("actionId"));
        assertFalse(r.has("dl"), "receipts carry no link");

        assertEquals(1, opens.size());
        assertEquals(NID, opens.get(0).nid);
        assertEquals("opened", opens.get(0).type);
        assertEquals("https://x.test/a", opens.get(0).deepLink);
        assertEquals(NID, h.core.launchOpen().nid);
    }

    @Test
    @DisplayName("core drain: resume drains again: receipt queued and open emitted")
    void resumeDrainsAgainReceiptQueuedAndOpenEmitted() {
        FakePendingEvents pending = new FakePendingEvents();
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        h.core.start();
        final List<NotificationOpen> opens = new ArrayList<NotificationOpen>();
        h.core.addOpenedListener(o -> opens.add(o));
        assertNull(h.core.launchOpen());

        pending.store.add(iosEvent(NID, "opened"));
        h.core.onForeground();

        List<JSONObject> rs = receipts(h);
        assertEquals(1, rs.size());
        assertEquals(idFor(h.core, NID, "opened", null), rs.get(0).getString("messageId"));
        assertEquals(1, opens.size());
        assertEquals(NID, opens.get(0).nid);
        assertNull(h.core.launchOpen(), "a resume is not a launch");
    }

    @Test
    @DisplayName("core drain: duplicates collapse by messageId, within a drain and across drains")
    void duplicatesCollapseByMessageIdWithinAndAcrossDrains() {
        FakePendingEvents pending = new FakePendingEvents();
        pending.store.add(iosEvent(NID, "opened"));
        pending.store.add(iosEvent(NID, "opened", null, 1796212900000L, null, null));
        pending.store.add(androidEvent(NID, "2026-12-02T12:00:00.000Z", null, null));
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        final List<NotificationOpen> opens = new ArrayList<NotificationOpen>();
        h.core.addOpenedListener(o -> opens.add(o));
        h.core.start();
        assertEquals(1, receipts(h).size());

        // The same open again, after a drain (for example a second resume).
        pending.store.add(iosEvent(NID, "opened"));
        h.core.onForeground();

        assertEquals(1, receipts(h).size());
        assertEquals(1, opens.size());
    }

    @Test
    @DisplayName("core drain: an action tap is its own receipt and open; dismissals are receipts only")
    void actionTapIsItsOwnReceiptAndOpenDismissalsAreReceiptsOnly() {
        FakePendingEvents pending = new FakePendingEvents();
        pending.store.add(iosEvent(NID, "action_tapped", "reply", AT, null, null));
        pending.store.add(iosEvent(NID, "action_tapped", "snooze", AT, null, null));
        pending.store.add(iosEvent(NID2, "dismissed", null, AT, null, null));
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        final List<NotificationOpen> opens = new ArrayList<NotificationOpen>();
        h.core.addOpenedListener(o -> opens.add(o));
        h.core.start();

        List<JSONObject> rs = receipts(h);
        assertEquals(Arrays.asList(
                idFor(h.core, NID, "action_tapped", "reply"),
                idFor(h.core, NID, "action_tapped", "snooze"),
                idFor(h.core, NID2, "dismissed", null)), messageIds(rs));
        assertEquals("reply", rs.get(0).getString("actionId"));
        assertFalse(rs.get(2).has("actionId"));

        List<String> types = new ArrayList<String>();
        for (NotificationOpen o : opens) {
            types.add(o.type + ":" + o.actionId);
        }
        assertEquals(Arrays.asList("action_tapped:reply", "action_tapped:snooze"), types);
    }

    @Test
    @DisplayName("core drain: iOS shape: ms timestamp and metadata text become a receipt with an object m")
    void iosShapeMsTimestampAndMetadataTextBecomeReceiptWithObjectM() throws Exception {
        FakePendingEvents pending = new FakePendingEvents();
        pending.store.add(iosEvent(NID, "opened", null, 1796212800500L, null, props("campaign", "spring", "n", 2)));
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        h.core.start();

        List<JSONObject> rs = receipts(h);
        assertEquals(1, rs.size());
        assertEquals("2026-12-02T12:00:00.500Z", rs.get(0).getString("ts"));
        assertJson("{\"campaign\":\"spring\",\"n\":2}", rs.get(0).get("m"));
        assertJson("{\"campaign\":\"spring\",\"n\":2}", h.core.launchOpen().metadata);
    }

    @Test
    @DisplayName("core drain: malformed events are dropped without failing the drain")
    void malformedEventsAreDroppedWithoutFailingTheDrain() {
        FakePendingEvents pending = new FakePendingEvents();
        pending.store.add(iosEvent("not-a-nid", "opened", null, 1L, null, null));
        pending.store.add(iosEvent(NID, "exploded", null, AT, null, null));
        pending.store.add(iosEvent(NID, "action_tapped", null, AT, null, null));
        pending.store.add(json("{\"nid\":\"" + NID2 + "\",\"ts\":\"garbage\"}"));
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        h.core.start();

        // The last one has no usable time; it falls back to the clock and is kept.
        List<JSONObject> rs = receipts(h);
        assertEquals(1, rs.size());
        assertEquals(NID2, rs.get(0).getString("nid"));
        assertEquals("2026-12-02T12:00:00.000Z", rs.get(0).getString("ts"));
    }

    @Test
    @DisplayName("core drain: a failing store never throws to the host and leaves state usable")
    void aFailingStoreNeverThrowsToTheHostAndLeavesStateUsable() {
        FakePendingEvents pending = new FakePendingEvents();
        pending.throwOnDrain = true;
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        h.core.start();
        h.core.track("still works", null);
        List<JSONObject> items = h.queued();
        assertEquals(1, items.size());
        assertEquals("still works", items.get(0).getString("name"));
        assertNull(h.core.launchOpen());
    }

    @Test
    @DisplayName("core drain: without a pending source nothing is drained")
    void withoutAPendingSourceNothingIsDrained() {
        CoreHarness h = new CoreHarness(quiet());
        h.core.start();
        h.core.onForeground();
        assertTrue(h.queued().isEmpty());
    }

    // --- runtime --------------------------------------------------------------------------------

    @Test
    @DisplayName("runtime: getInitialOpen returns the launch open once")
    void getInitialOpenReturnsTheLaunchOpenOnce() {
        FakePendingEvents pending = new FakePendingEvents();
        pending.store.add(iosEvent(NID, "opened"));
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        AmazoflowRuntime rt = new AmazoflowRuntime();
        init(rt, h, true);

        Got first = new Got();
        rt.getInitialOpen(first);
        assertEquals(NID, first.value.nid);
        assertEquals("opened", first.value.type);
        Got second = new Got();
        rt.getInitialOpen(second);
        assertTrue(second.called);
        assertNull(second.value);
        rt.shutdown();
    }

    @Test
    @DisplayName("runtime: getInitialOpen called before initialize waits for the start drain")
    void getInitialOpenCalledBeforeInitializeWaitsForTheStartDrain() {
        FakePendingEvents pending = new FakePendingEvents();
        pending.store.add(androidEvent(NID2, "2026-12-02T12:00:00.000Z", null, null));
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        AmazoflowRuntime rt = new AmazoflowRuntime();
        Got early = new Got();
        rt.getInitialOpen(early);

        assertFalse(early.called);
        assertEquals(0, pending.drains, "no drain before initialize");

        init(rt, h, true);
        assertEquals(NID2, early.value.nid);
        Got again = new Got();
        rt.getInitialOpen(again);
        assertNull(again.value);
        rt.shutdown();
    }

    @Test
    @DisplayName("runtime: onOpened subscribed before initialize gets the launch open and later resumes")
    void onOpenedSubscribedBeforeInitializeGetsTheLaunchOpenAndLaterResumes() {
        FakePendingEvents pending = new FakePendingEvents();
        pending.store.add(iosEvent(NID, "opened"));
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START, pending);
        AmazoflowRuntime rt = new AmazoflowRuntime();
        final List<String> seen = new ArrayList<String>();
        rt.addOpenedListener(o -> seen.add(o.nid));

        init(rt, h, true);
        assertEquals(Arrays.asList(NID), seen);

        pending.store.add(iosEvent(NID2, "action_tapped", "go", AT, null, null));
        h.core.onForeground();
        assertEquals(Arrays.asList(NID, NID2), seen);
        rt.shutdown();
    }

    @Test
    @DisplayName("runtime: no launch open: getInitialOpen is null; disabled SDK also answers null")
    void noLaunchOpenGivesNullAndDisabledSdkAlsoAnswersNull() {
        CoreHarness h = new CoreHarness(quiet(), new MemoryStateStore(), new FakeDeviceInfo(), START,
                new FakePendingEvents());
        AmazoflowRuntime rt = new AmazoflowRuntime();
        init(rt, h, true);
        Got none = new Got();
        rt.getInitialOpen(none);
        assertNull(none.value);
        rt.shutdown();

        AmazoflowRuntime rt2 = new AmazoflowRuntime();
        init(rt2, new CoreHarness(quiet()), false);
        Got disabled = new Got();
        rt2.getInitialOpen(disabled);
        assertTrue(disabled.called);
        assertNull(disabled.value);
    }

    private static List<String> messageIds(List<JSONObject> items) {
        List<String> out = new ArrayList<String>();
        for (JSONObject i : items) {
            out.add(i.getString("messageId"));
        }
        return out;
    }
}
