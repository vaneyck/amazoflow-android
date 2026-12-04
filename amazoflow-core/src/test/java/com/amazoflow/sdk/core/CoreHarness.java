package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.json.JSONObject;

/**
 * Port of the Dart {@code test/support/harness.dart} and {@code test/support/fakes.dart}. Builds an
 * {@link AmazoflowCore} with fakes and direct executors, so every operation runs inline and deterministically.
 */
final class CoreHarness {

    static final String PUBLISHABLE_KEY = "pk_test_abcdefghijklmnopqrstuvwx";

    /** 2026-12-02T12:00:00.000Z, the Dart default clock. */
    static final long START = IsoTime.parse("2026-12-02T12:00:00.000Z");

    static final String NID = "n_abcdefghijklmnopqrst";
    static final String NID2 = "n_abcdefghijklmnopqrsu";

    /** Runs every task inline on the calling thread. */
    static final Executor DIRECT = new Executor() {
        @Override
        public void execute(Runnable r) {
            r.run();
        }
    };

    final FakeClock clock;
    final MemoryStateStore state;
    final FakeDeviceInfo info;
    final FakeTransport transport;
    final MemoryOutboxStore outbox;
    final FakeTimers timers;
    final AmazoflowCore core;

    /** Options the Dart harness used: host, a one-hour flush interval, and the caller's toggles. */
    CoreHarness(AmazoflowOptions options) {
        this(options, new MemoryStateStore(), new FakeDeviceInfo(), START, null);
    }

    CoreHarness(AmazoflowOptions options, MemoryStateStore state) {
        this(options, state, new FakeDeviceInfo(), START, null);
    }

    CoreHarness(AmazoflowOptions options, MemoryStateStore state, FakeDeviceInfo info) {
        this(options, state, info, START, null);
    }

    CoreHarness(AmazoflowOptions options, MemoryStateStore state, FakeDeviceInfo info, long startMillis,
                PendingEventSource pending) {
        this.clock = new FakeClock(startMillis);
        this.state = state;
        this.info = info;
        this.transport = new FakeTransport();
        this.outbox = new MemoryOutboxStore(MemoryOutboxStore.DEFAULT_MAX_QUEUE,
                MemoryOutboxStore.DEFAULT_MAX_AGE_MS, clock);
        this.timers = new FakeTimers();
        AmazoflowOptions effective = new AmazoflowOptions.Builder()
                .host("https://example.test")
                .flushIntervalMs(3600000L)
                .batchSize(options.batchSize)
                .maxQueue(options.maxQueue)
                .autocaptureLifecycle(options.autocaptureLifecycle)
                .autocaptureScreens(options.autocaptureScreens)
                .debugLogging(options.debugLogging)
                .build();
        this.core = new AmazoflowCore(PUBLISHABLE_KEY, effective, outbox, state, info, transport, clock,
                new CounterUuid(), timers, new Backoff(), pending, DIRECT, DIRECT);
    }

    /** The Dart {@code _quiet} options: no lifecycle and no screen autocapture. */
    static AmazoflowOptions quiet() {
        return new AmazoflowOptions.Builder().autocaptureLifecycle(false).autocaptureScreens(false).build();
    }

    /** The Dart default options. */
    static AmazoflowOptions defaults() {
        return new AmazoflowOptions.Builder().build();
    }

    /** All items still in the outbox, oldest first. */
    List<JSONObject> queued() {
        return outbox.peek(1000);
    }

    /** The kinds of the queued items, in order. */
    List<String> queuedKinds() {
        List<String> kinds = new ArrayList<String>();
        for (JSONObject i : queued()) {
            kinds.add(String.valueOf(i.opt("kind")));
        }
        return kinds;
    }

    void advance(long millis) {
        clock.advance(millis);
    }

    // --- fakes ------------------------------------------------------------------------------------

    /** A clock the test moves by hand. */
    static final class FakeClock implements Clock {
        private final AtomicLong now;

        FakeClock(long start) {
            this.now = new AtomicLong(start);
        }

        @Override
        public long nowMillis() {
            return now.get();
        }

        void advance(long millis) {
            now.addAndGet(millis);
        }
    }

    /** Ids {@code uuid0000-0000-4000-8000-000000000000}, counting up. */
    static final class CounterUuid implements AmazoflowCore.UuidSource {
        private final AtomicInteger n = new AtomicInteger();

        @Override
        public String next() {
            return String.format("uuid%04d-0000-4000-8000-000000000000", n.getAndIncrement());
        }
    }

    /** Records scheduled timers. Nothing fires until the test asks. */
    static final class FakeTimers implements TimerFactory {
        static final class Entry {
            final long delayMs;
            final Runnable fire;
            /** True once cancelled or fired. */
            boolean done;

            Entry(long delayMs, Runnable fire) {
                this.delayMs = delayMs;
                this.fire = fire;
            }
        }

        private final List<Entry> entries = new ArrayList<Entry>();

        @Override
        public Cancellable schedule(long delayMs, final Runnable fire) {
            final Entry entry;
            synchronized (this) {
                entry = new Entry(delayMs, fire);
                entries.add(entry);
            }
            return new Cancellable() {
                @Override
                public void cancel() {
                    synchronized (FakeTimers.this) {
                        entry.done = true;
                    }
                }
            };
        }

        /** Delays of the timers still waiting to fire, in scheduling order. */
        synchronized List<Long> activeDelays() {
            List<Long> out = new ArrayList<Long>();
            for (Entry e : entries) {
                if (!e.done) {
                    out.add(e.delayMs);
                }
            }
            return out;
        }

        /** Fires the most recently scheduled timer that is still waiting. Returns false when there is none. */
        boolean fireLatest() {
            Entry target = null;
            synchronized (this) {
                for (Entry e : entries) {
                    if (!e.done) {
                        target = e;
                    }
                }
                if (target == null) {
                    return false;
                }
                target.done = true;
            }
            target.fire.run();
            return true;
        }
    }

    /** Device facts the test can change between launches. */
    static final class FakeDeviceInfo implements DeviceInfoSource {
        volatile RawDeviceInfo info;

        FakeDeviceInfo() {
            this(defaultInfo());
        }

        FakeDeviceInfo(RawDeviceInfo info) {
            this.info = info;
        }

        @Override
        public RawDeviceInfo read() {
            return info;
        }
    }

    /** The default device as a builder, as in Dart {@code FakeDeviceInfo}. */
    static RawDeviceInfo.Builder defaultBuilder() {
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
        b.notificationAuthorization = "authorized";
        b.darkMode = Boolean.FALSE;
        b.textScale = 1.0;
        return b;
    }

    /** The default device. */
    static RawDeviceInfo defaultInfo() {
        return defaultBuilder().build();
    }

    /** A device with the given app version and build (null for none), other facts as in the default. */
    static RawDeviceInfo infoWithVersion(String appVersion, String appBuild) {
        RawDeviceInfo.Builder b = defaultBuilder();
        b.appVersion = appVersion;
        b.appBuild = appBuild;
        return b.build();
    }

    /** Stands in for the native pending-events store: a drain returns everything and clears it. */
    static final class FakePendingEvents implements PendingEventSource {
        final List<JSONObject> store = new ArrayList<JSONObject>();
        int drains;
        boolean throwOnDrain;

        @Override
        public synchronized List<JSONObject> drainPendingEvents() {
            drains++;
            if (throwOnDrain) {
                throw new IllegalStateException("channel down");
            }
            List<JSONObject> out = new ArrayList<JSONObject>(store);
            store.clear();
            return out;
        }
    }

    /** An event as the Android store writes it: no {@code type}, ISO {@code ts}. */
    static JSONObject androidEvent(String nid, String ts, String dl, Map<String, ?> m) {
        JSONObject o = new JSONObject();
        put(o, "nid", nid);
        put(o, "ts", ts);
        put(o, "origin", "push");
        if (dl != null) {
            put(o, "dl", dl);
        }
        if (m != null) {
            put(o, "m", new JSONObject(m).toString());
        }
        return o;
    }

    /** An event as the iOS store writes it: {@code type}, {@code at} in epoch ms, {@code m} as JSON text. */
    static JSONObject iosEvent(String nid, String type, String actionId, long atMs, String dl, Map<String, ?> m) {
        JSONObject o = new JSONObject();
        put(o, "type", type);
        put(o, "nid", nid);
        put(o, "at", atMs);
        if (actionId != null) {
            put(o, "actionId", actionId);
        }
        if (dl != null) {
            put(o, "dl", dl);
        }
        if (m != null) {
            put(o, "m", new JSONObject(m).toString());
        }
        return o;
    }

    static JSONObject iosEvent(String nid, String type) {
        return iosEvent(nid, type, null, 1796212800000L, null, null);
    }

    static JSONObject json(String text) {
        return new JSONObject(text);
    }

    /** A string-keyed map from alternating key and value arguments. */
    static Map<String, Object> props(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    /** Asserts that a JSON object or array equals the expected text, ignoring key order. */
    static void assertJson(String expected, Object actual) {
        assertTrue(new JSONObject(expected).similar(actual), "expected " + expected + " but was " + actual);
    }

    /** Names of the given items, for items of kind {@code event}, in order. */
    static List<String> namesOf(List<JSONObject> items) {
        List<String> names = new ArrayList<String>();
        for (JSONObject i : items) {
            if ("event".equals(i.opt("kind"))) {
                names.add(String.valueOf(i.opt("name")));
            }
        }
        return names;
    }

    /** The first event with this name. */
    static JSONObject eventNamed(List<JSONObject> items, String name) {
        for (JSONObject i : items) {
            if ("event".equals(i.opt("kind")) && name.equals(i.opt("name"))) {
                return i;
            }
        }
        throw new AssertionError("no event named " + name);
    }

    /** Items the transport received in batches, then items still queued. */
    List<JSONObject> allItems() {
        List<JSONObject> out = new ArrayList<JSONObject>();
        for (FakeTransport.Recorded b : transport.batches()) {
            try {
                out.addAll(b.items());
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
        out.addAll(queued());
        return out;
    }

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
