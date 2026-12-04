package com.amazoflow.sdk.core;

import static com.amazoflow.sdk.core.CoreHarness.props;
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

/**
 * Port of Dart {@code test/runtime_test.dart}. The runtime uses a fake clock shared with the harness core, and
 * every call runs inline, so nothing waits on real time.
 */
class RuntimeTest {

    /** Initialises the runtime with the harness core, lifecycle capture off and screen capture on. */
    private static void init(AmazoflowRuntime rt, final CoreHarness h, boolean enabled) {
        rt.initialize(CoreHarness.PUBLISHABLE_KEY,
                new AmazoflowOptions.Builder().enabled(enabled).autocaptureLifecycle(false)
                        .autocaptureScreens(true).build(),
                (key, options) -> h.core);
    }

    /**
     * Harness options as in the Dart runtime test: no lifecycle capture, screen capture on, and a batch size large
     * enough that nothing flushes on its own.
     */
    private static CoreHarness harness(int batchSize) {
        return new CoreHarness(new AmazoflowOptions.Builder().autocaptureLifecycle(false)
                .batchSize(batchSize).build());
    }

    @Test
    @DisplayName("calls before initialize are queued and replayed in order")
    void callsBeforeInitializeAreQueuedAndReplayedInOrder() {
        CoreHarness h = harness(50);
        AmazoflowRuntime rt = new AmazoflowRuntime(h.clock);
        rt.identify("user-1", props("email", "a@b.c"));
        rt.track("First", null);
        rt.setUserProperties(props("plan", "pro"));
        rt.screenView("/early");
        rt.track("Second", null);
        assertNull(rt.installationId());
        assertTrue(h.queued().isEmpty());

        init(rt, h, true);

        List<String> kinds = new ArrayList<String>();
        for (JSONObject i : h.queued()) {
            kinds.add("event".equals(i.opt("kind")) ? String.valueOf(i.opt("name")) : String.valueOf(i.opt("kind")));
        }
        assertEquals(Arrays.asList("identify", "First", "user_properties", "screen_view", "Second"), kinds);
        assertEquals(h.core.installationId(), rt.installationId());
        rt.shutdown();
    }

    @Test
    @DisplayName("queued items keep the timestamp of the call")
    void queuedItemsKeepTheTimestampOfTheCall() {
        CoreHarness h = harness(50);
        AmazoflowRuntime rt = new AmazoflowRuntime(h.clock);
        rt.track("Early", null);
        h.advance(20);
        init(rt, h, true);

        List<JSONObject> items = h.queued();
        assertEquals(1, items.size());
        assertEquals("2026-12-02T12:00:00.000Z", items.get(0).getString("ts"));
        rt.shutdown();
    }

    @Test
    @DisplayName("disabled SDK ignores everything")
    void disabledSdkIgnoresEverything() {
        CoreHarness h = harness(50);
        AmazoflowRuntime rt = new AmazoflowRuntime(h.clock);
        rt.track("Early", null);
        init(rt, h, false);
        rt.track("Late", null);
        rt.identify("u", null);
        rt.flush(() -> { });
        assertTrue(h.queued().isEmpty());
        assertNull(rt.installationId());
    }

    @Test
    @DisplayName("initialize twice is ignored; a failing factory does not throw")
    void initializeTwiceIsIgnoredAndAFailingFactoryDoesNotThrow() {
        CoreHarness h = harness(50);
        AmazoflowRuntime rt = new AmazoflowRuntime(h.clock);
        init(rt, h, true);
        init(rt, h, true);
        rt.shutdown();

        AmazoflowRuntime rt2 = new AmazoflowRuntime(h.clock);
        rt2.initialize(CoreHarness.PUBLISHABLE_KEY, null, (key, options) -> {
            throw new IllegalStateException("boom");
        });
        rt2.track("still fine", null);
        assertNull(rt2.installationId());
    }

    @Test
    @DisplayName("facade methods never throw even with garbage input")
    void facadeMethodsNeverThrowEvenWithGarbageInput() {
        CoreHarness h = harness(50);
        AmazoflowRuntime rt = new AmazoflowRuntime(h.clock);
        init(rt, h, true);
        rt.track("", props("a", new Object()));
        rt.identify("", null);
        rt.setPushToken(null);
        rt.flush(() -> { });
        rt.shutdown();
    }

    @Test
    @DisplayName("pre-initialize queue keeps the first calls and drops those beyond the cap")
    void preInitializeQueueKeepsTheFirstCallsAndDropsThoseBeyondTheCap() {
        CoreHarness h = harness(5000);
        AmazoflowRuntime rt = new AmazoflowRuntime(h.clock);
        for (int i = 0; i < AmazoflowRuntime.MAX_PENDING_CALLS + 5; i++) {
            rt.track("e" + i, null);
        }
        init(rt, h, true);
        List<JSONObject> items = h.queued();
        assertEquals(AmazoflowRuntime.MAX_PENDING_CALLS, items.size());
        assertEquals("e0", items.get(0).getString("name"));
        rt.shutdown();
    }

    @Test
    @DisplayName("a flush queued before initialize runs, and its callback fires, once the core starts")
    void aFlushQueuedBeforeInitializeRunsOnceTheCoreStarts() {
        CoreHarness h = harness(50);
        AmazoflowRuntime rt = new AmazoflowRuntime(h.clock);
        rt.track("a", null);
        final boolean[] done = {false};
        rt.flush(() -> done[0] = true);
        assertFalse(done[0]);

        init(rt, h, true);

        assertTrue(done[0]);
        assertEquals(1, h.transport.batches().size());
        rt.shutdown();
    }

    @Test
    @DisplayName("app lifecycle calls do nothing before the core is ready and reach it after")
    void appLifecycleCallsDoNothingBeforeTheCoreIsReadyAndReachItAfter() {
        CoreHarness h = harness(50);
        AmazoflowRuntime rt = new AmazoflowRuntime(h.clock);
        rt.appDidEnterBackground();
        rt.appDidEnterForeground();
        assertTrue(h.queued().isEmpty());
        assertTrue(h.transport.requests().isEmpty());

        init(rt, h, true);
        rt.track("a", null);
        rt.appDidEnterBackground();
        assertEquals(1, h.transport.batches().size());
        rt.shutdown();
    }
}
