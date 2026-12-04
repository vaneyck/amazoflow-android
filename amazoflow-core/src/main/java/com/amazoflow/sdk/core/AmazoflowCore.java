package com.amazoflow.sdk.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The SDK instance behind the {@code Amazoflow} facade. Port of the Dart {@code AmazoflowCore} in {@code core.dart}.
 *
 * <p><b>Threading.</b> All core state is touched on one logical core thread (the {@code coreExecutor}). Network
 * work runs on the sync thread (the {@code syncExecutor}). Every public operation posts its work to the core
 * executor and returns at once; nothing blocks the caller. Getters may be called from any thread.
 *
 * <p>The state object ({@code state.json}) is guarded by {@code stateLock}; every save writes a deep copy.
 * Lock order: the {@link ProfileTracker} monitor is taken before {@code stateLock}, never the other way round.
 *
 * <p>Every public operation is guarded: a failure is logged through {@link AfLog} and never thrown to the host.
 */
public final class AmazoflowCore {

    /** Session timeout: 30 minutes, as in the Dart {@code sessionTimeout}. */
    public static final long SESSION_TIMEOUT_MS = 30L * 60L * 1000L;

    /** Source of message and session ids. Must be safe to call from any thread. */
    public interface UuidSource {
        /** @return a new id, for example a UUID v4 */
        String next();
    }

    /** Receives each notification open drained from the native store. Called on the core thread. */
    public interface OpenListener {
        /** @param open the open, after its receipt has been queued */
        void onOpened(NotificationOpen open);
    }

    /**
     * Production timers: a single daemon thread named {@code af-timers}, backed by a
     * {@link ScheduledExecutorService}.
     */
    public static final class ScheduledTimers implements TimerFactory {
        private final ScheduledExecutorService service;

        /** Creates the timer thread. */
        public ScheduledTimers() {
            this.service = Executors.newSingleThreadScheduledExecutor(daemonThreads("af-timers"));
        }

        @Override
        public Cancellable schedule(long delayMs, Runnable fire) {
            final ScheduledFuture<?> future = service.schedule(fire, delayMs, TimeUnit.MILLISECONDS);
            return new Cancellable() {
                @Override
                public void cancel() {
                    future.cancel(false);
                }
            };
        }
    }

    private final String publishableKey;
    private final AmazoflowOptions options;
    private final OutboxStore outbox;
    private final StateStore stateStore;
    private final DeviceInfoSource deviceInfo;
    private final HttpTransport transport;
    private final Clock clock;
    private final UuidSource uuid;
    private final TimerFactory timers;
    private final Backoff backoff;
    private final PendingEventSource pendingEvents;
    private final Executor coreExecutor;
    private final Executor syncExecutor;
    private final AfLog log;

    /** Guards {@link #state}. Held while the state is saved. */
    private final Object stateLock = new Object();
    /** The state object. Guarded by {@link #stateLock}. */
    private JSONObject state = new JSONObject();

    private final CopyOnWriteArrayList<OpenListener> openListeners = new CopyOnWriteArrayList<OpenListener>();

    // Core-thread only.
    private final Set<String> seenReceiptIds = new HashSet<String>();
    private boolean startAttempted;
    private boolean disposed;
    private Cancellable flushTimer;
    private Long sessionStartMs;
    private Long backgroundedAtMs;
    private String screen;

    // Written on the core thread, read from any thread.
    private volatile boolean started;
    private volatile String installationId;
    private volatile String userId;
    private volatile String sessionId;
    private volatile NotificationOpen launchOpen;
    private volatile SyncEngine engine;
    private volatile ProfileTracker profile;

    /**
     * Creates the core with every seam injected. Does no I/O: call {@link #start()}.
     *
     * @param publishableKey the publishable key
     * @param options        SDK options
     * @param outbox         durable queue of wire items
     * @param stateStore     persisted state
     * @param deviceInfo     device facts
     * @param transport      blocking HTTP, called on the sync executor
     * @param clock          source of the current time
     * @param uuid           source of message and session ids
     * @param timers         schedules the periodic flush and retries
     * @param backoff        retry policy; null means {@code new Backoff()}
     * @param pendingEvents  native pending notification events; null disables the drain
     * @param coreExecutor   single-thread executor for all core state
     * @param syncExecutor   single-thread executor for network work
     */
    public AmazoflowCore(String publishableKey, AmazoflowOptions options, OutboxStore outbox, StateStore stateStore,
                         DeviceInfoSource deviceInfo, HttpTransport transport, Clock clock, UuidSource uuid,
                         TimerFactory timers, Backoff backoff, PendingEventSource pendingEvents,
                         Executor coreExecutor, Executor syncExecutor) {
        this.publishableKey = publishableKey;
        this.options = options;
        this.outbox = outbox;
        this.stateStore = stateStore;
        this.deviceInfo = deviceInfo;
        this.transport = transport;
        this.clock = clock;
        this.uuid = uuid;
        this.timers = timers;
        this.backoff = backoff;
        this.pendingEvents = pendingEvents;
        this.coreExecutor = coreExecutor;
        this.syncExecutor = syncExecutor;
        this.log = new AfLog(options.debugLogging);
    }

    /**
     * Production-style constructor: system clock, UUID v4 ids, {@link UrlConnectionTransport}, a
     * {@link ScheduledTimers} timer thread, a new {@link Backoff}, and the single-thread executors
     * {@code af-core} and {@code af-sync}.
     *
     * @param publishableKey the publishable key
     * @param options        SDK options
     * @param outbox         durable queue of wire items
     * @param stateStore     persisted state
     * @param deviceInfo     device facts
     * @param pendingEvents  native pending notification events; null disables the drain
     */
    public AmazoflowCore(String publishableKey, AmazoflowOptions options, OutboxStore outbox, StateStore stateStore,
                         DeviceInfoSource deviceInfo, PendingEventSource pendingEvents) {
        this(publishableKey, options, outbox, stateStore, deviceInfo, new UrlConnectionTransport(), Clock.SYSTEM,
                new UuidSource() {
                    @Override
                    public String next() {
                        return UuidUtil.v4();
                    }
                },
                new ScheduledTimers(), new Backoff(), pendingEvents,
                Executors.newSingleThreadExecutor(daemonThreads("af-core")),
                Executors.newSingleThreadExecutor(daemonThreads("af-sync")));
    }

    // --- lifecycle -------------------------------------------------------------------------------

    /** Starts the core: loads state, launch lifecycle events, and the launch drain. Idempotent. */
    public void start() {
        start(null);
    }

    /**
     * Starts the core as {@link #start()} does, then runs {@code onDone} on the core thread. The launch open
     * (see {@link #launchOpen()}) is set when {@code onDone} runs. Check {@link #isStarted()} to learn whether
     * the start succeeded.
     *
     * @param onDone run on the core thread after the start attempt; may be null
     */
    public void start(final Runnable onDone) {
        onCore("start", () -> {
            startOnCore();
            runQuietly(onDone, "start callback");
        });
    }

    /**
     * @return true once {@link #start()} has completed successfully
     */
    public boolean isStarted() {
        return started;
    }

    private void startOnCore() {
        if (startAttempted) {
            return;
        }
        startAttempted = true;
        try {
            String installId;
            synchronized (stateLock) {
                JSONObject loaded = stateStore.load();
                state = loaded != null ? loaded : new JSONObject();
                installId = Installation.ensureId(state, new StateStore() {
                    @Override
                    public JSONObject load() {
                        return stateStore.load();
                    }

                    @Override
                    public void save(JSONObject ignored) {
                        // Saves the live state as a copy; Installation writes into the same object.
                        saveStateLocked();
                    }
                }, () -> uuid.next());
                installationId = installId;
                userId = stringOf(state, "userId");
                if (stringOf(state, "firstOpenAt") == null) {
                    putStateLocked("firstOpenAt", IsoTime.format(clock.nowMillis()));
                    saveStateLocked();
                }
            }

            SyncClient client = new SyncClient(options.host, publishableKey, installId, transport, clock, true,
                    SyncClient.DEFAULT_TIMEOUT_MS, options.sdkWrapper, log);
            final ProfileTracker tracker = new ProfileTracker(
                    new ProfileCollector(deviceInfo, options.sdkWrapper, log),
                    storedProfile(),
                    stateString("profileHash"),
                    client,
                    new ProfileTracker.DeltaSink() {
                        @Override
                        public void enqueue(JSONObject delta) {
                            enqueueProfileDelta(delta);
                        }
                    },
                    new ProfileTracker.PersistSink() {
                        @Override
                        public void persist(JSONObject p, String hash) {
                            persistProfile(p, hash);
                        }
                    },
                    stateString("pushToken"),
                    stateString("firstOpenAt"),
                    log);
            profile = tracker;
            engine = new SyncEngine(outbox, client, options.batchSize, () -> tracker.ensureRegistered(), backoff,
                    clock, log, timers, () -> flushAsync(false));
            armFlushTimer();

            launchOnCore(clock.nowMillis());
            drainOnCore(true);
            started = true;
        } catch (Throwable e) {
            log.d("start failed: " + e);
        }
    }

    /** Stops timers and the engine, and drops the open listeners. Later calls still queue but never send. */
    public void dispose() {
        onCore("dispose", () -> disposeOnCore());
    }

    private void disposeOnCore() {
        if (disposed) {
            return;
        }
        disposed = true;
        Cancellable t = flushTimer;
        flushTimer = null;
        if (t != null) {
            t.cancel();
        }
        SyncEngine e = engine;
        if (e != null) {
            e.dispose();
        }
        openListeners.clear();
    }

    // --- public operations ------------------------------------------------------------------------

    /**
     * Queues a {@code track} event, stamped with the current time.
     *
     * @param name       the event name (1 to 64 characters)
     * @param properties the properties, or null
     */
    public void track(String name, Map<String, ?> properties) {
        track(name, properties, clock.nowMillis());
    }

    /**
     * Queues a {@code track} event with an explicit time.
     *
     * @param name       the event name
     * @param properties the properties, or null
     * @param atMillis   the time of the call, epoch milliseconds
     */
    public void track(String name, Map<String, ?> properties, long atMillis) {
        onCore("track", () -> trackOnCore(name, properties, atMillis));
    }

    /**
     * Sets the user id. Queues an {@code identify} item unless the user is already identified.
     *
     * @param userId the user id
     * @param traits {@code email}, {@code name} and {@code photoUrl} are kept; others dropped; may be null
     */
    public void identify(String userId, Map<String, ?> traits) {
        identify(userId, traits, clock.nowMillis());
    }

    /**
     * @param userId   the user id
     * @param traits   traits, or null
     * @param atMillis the time of the call, epoch milliseconds
     */
    public void identify(String userId, Map<String, ?> traits, long atMillis) {
        onCore("identify", () -> identifyOnCore(userId, traits, atMillis));
    }

    /** Clears the user id. Queues a {@code reset} item only when a user is identified. */
    public void reset() {
        reset(clock.nowMillis());
    }

    /** @param atMillis the time of the call, epoch milliseconds */
    public void reset(long atMillis) {
        onCore("reset", () -> resetOnCore(atMillis));
    }

    /**
     * Queues a {@code user_properties} item.
     *
     * @param properties non-empty scalar values only
     */
    public void setUserProperties(Map<String, ?> properties) {
        setUserProperties(properties, clock.nowMillis());
    }

    /**
     * @param properties user properties
     * @param atMillis   the time of the call, epoch milliseconds
     */
    public void setUserProperties(Map<String, ?> properties, long atMillis) {
        onCore("setUserProperties", () -> setUserPropertiesOnCore(properties, atMillis));
    }

    /**
     * Sets or clears the FCM token and refreshes the profile.
     *
     * @param token the token; null or empty clears it
     */
    public void setPushToken(String token) {
        onCore("setPushToken", () -> setPushTokenOnCore(token));
    }

    /**
     * Records a screen view when {@code autocaptureScreens} is on. Later events carry the route as their screen.
     *
     * @param route the route; null or empty is ignored
     */
    public void screenView(String route) {
        screenView(route, clock.nowMillis());
    }

    /**
     * @param route    the route
     * @param atMillis the time of the call, epoch milliseconds
     */
    public void screenView(String route, long atMillis) {
        onCore("screen_view", () -> screenViewOnCore(route, atMillis));
    }

    /** Forces a flush of the outbox (registering the device first when needed). Returns at once. */
    public void flush() {
        flush(null);
    }

    /**
     * Forces a flush, then runs {@code onDone} on the sync thread.
     *
     * @param onDone run after the flush attempt; may be null
     */
    public void flush(final Runnable onDone) {
        onCore("flush", () -> flushOnCore(onDone));
    }

    /**
     * Drains the native pending store: queues one receipt per distinct messageId, then delivers the opens.
     * Drains run one at a time on the core thread.
     *
     * @param launch true for the start drain, which sets {@link #launchOpen()}
     */
    public void drainNotifications(final boolean launch) {
        onCore("notification drain", () -> drainOnCore(launch));
    }

    /** The app moved to the background: persists the session and flushes. */
    public void onBackground() {
        final long now = clock.nowMillis();
        onCore("background", () -> onBackgroundOnCore(now));
    }

    /** The app returned to the foreground: drains, applies the session timeout, refreshes the profile. */
    public void onForeground() {
        onCore("foreground", () -> onForegroundOnCore());
    }

    /**
     * Registers a listener for notification opens. Safe before {@link #start()}.
     *
     * @param listener the listener; null is ignored
     */
    public void addOpenedListener(OpenListener listener) {
        if (listener != null) {
            openListeners.addIfAbsent(listener);
        }
    }

    /** @param listener a listener previously added */
    public void removeOpenedListener(OpenListener listener) {
        openListeners.remove(listener);
    }

    // --- read-only getters ------------------------------------------------------------------------

    /** @return the installation id, or null before {@link #start()} */
    public String installationId() {
        return installationId;
    }

    /** @return the identified user id, or null */
    public String userId() {
        return userId;
    }

    /** @return the current session id, or null */
    public String sessionId() {
        return sessionId;
    }

    /** @return the open that launched the app (the newest open found by the start drain), or null */
    public NotificationOpen launchOpen() {
        return launchOpen;
    }

    /** @return the sync engine, or null before {@link #start()} */
    public SyncEngine engine() {
        return engine;
    }

    /** @return the profile tracker, or null before {@link #start()} */
    public ProfileTracker profile() {
        return profile;
    }

    // --- core thread: items and events ------------------------------------------------------------

    private void trackOnCore(String name, Map<String, ?> properties, long atMillis) {
        String bad = Validation.eventName(name);
        if (bad == null) {
            bad = Validation.properties(properties);
        }
        if (bad != null) {
            log.d("dropped event \"" + name + "\": " + bad);
            return;
        }
        event(name, atMillis, toJsonObject(properties), false, null, null);
    }

    private void identifyOnCore(String newUserId, Map<String, ?> traits, long atMillis) {
        String bad = Validation.userId(newUserId);
        if (bad != null) {
            log.d("dropped identify: " + bad);
            return;
        }
        if (newUserId.equals(userId)) {
            return;
        }
        Map<String, Object> filtered = Validation.filterTraits(traits);
        int kept = filtered == null ? 0 : filtered.size();
        if (traits != null && traits.size() != kept) {
            log.d("identify: only email, name and photoUrl traits are sent");
        }
        JSONObject item = newItem("identify", atMillis);
        put(item, "userId", newUserId);
        if (filtered != null) {
            put(item, "traits", toJsonObject(filtered));
        }
        enqueue(item);
        userId = newUserId;
        synchronized (stateLock) {
            putStateLocked("userId", newUserId);
            saveStateLocked();
        }
    }

    private void resetOnCore(long atMillis) {
        if (userId == null) {
            return;
        }
        enqueue(newItem("reset", atMillis));
        userId = null;
        synchronized (stateLock) {
            putStateLocked("userId", null);
            saveStateLocked();
        }
    }

    private void setUserPropertiesOnCore(Map<String, ?> properties, long atMillis) {
        String bad = Validation.userProperties(properties);
        if (bad != null) {
            log.d("dropped user properties: " + bad);
            return;
        }
        JSONObject item = newItem("user_properties", atMillis);
        put(item, "properties", toJsonObject(properties));
        enqueue(item);
    }

    private void setPushTokenOnCore(String token) {
        String t = (token == null || token.isEmpty()) ? null : token;
        ProfileTracker p = profile;
        if (p == null) {
            return;
        }
        if (equal(t, p.getPushToken())) {
            return;
        }
        p.setPushToken(t);
        synchronized (stateLock) {
            putStateLocked("pushToken", t);
            saveStateLocked();
        }
        p.refresh();
    }

    private void screenViewOnCore(String route, long atMillis) {
        if (!options.autocaptureScreens) {
            return;
        }
        if (route == null || route.isEmpty()) {
            return;
        }
        screen = route;
        JSONObject props = new JSONObject();
        put(props, "route", route);
        event("screen_view", atMillis, props, true, null, route);
    }

    private void enqueueProfileDelta(JSONObject delta) {
        JSONObject item = newItem("profile", clock.nowMillis());
        put(item, "set", delta);
        enqueue(item);
    }

    /** Builds an event item: Dart {@code _event}. Overrides fall back to the current session and screen. */
    private void event(String name, long atMillis, JSONObject properties, boolean implicit, String sessionOverride,
                       String screenOverride) {
        String session = sessionOverride != null ? sessionOverride : sessionId;
        String current = screenOverride != null ? screenOverride : screen;
        JSONObject item = newItem("event", atMillis);
        put(item, "name", name);
        if (implicit) {
            put(item, "implicit", Boolean.TRUE);
        }
        if (properties != null && properties.length() > 0) {
            put(item, "properties", properties);
        }
        if (session != null) {
            put(item, "sessionId", session);
        }
        if (current != null) {
            put(item, "screen", current);
        }
        enqueue(item);
    }

    /** Builds an item with its id and timestamp: Dart {@code _item}. */
    private JSONObject newItem(String kind, long atMillis) {
        JSONObject item = new JSONObject();
        put(item, "messageId", uuid.next());
        put(item, "kind", kind);
        put(item, "ts", IsoTime.format(atMillis));
        return item;
    }

    /** Appends to the outbox and triggers a flush at the batch size: Dart {@code _enqueue}. */
    private void enqueue(JSONObject item) {
        outbox.add(item);
        if (outbox.count() >= options.batchSize) {
            flushAsync(false);
        }
    }

    // --- core thread: lifecycle -------------------------------------------------------------------

    private void launchOnCore(long now) {
        try {
            RawDeviceInfo raw = readDeviceInfo();
            String version = versionString(raw);
            String stored = stateString("appVersion");

            if (options.autocaptureLifecycle) {
                if (version != null) {
                    if (stored == null) {
                        event("app_installed", now, null, true, null, null);
                    } else if (!stored.equals(version)) {
                        JSONObject props = new JSONObject();
                        put(props, "from", stored);
                        put(props, "to", version);
                        event("app_updated", now, props, true, null, null);
                    }
                }
                resumeStoredSession(now);
                event("app_open", now, null, true, null, null);
                if (sessionId == null) {
                    startSession(now);
                }
            }
            if (version != null && !version.equals(stored)) {
                synchronized (stateLock) {
                    putStateLocked("appVersion", version);
                    saveStateLocked();
                }
            }
        } catch (Throwable e) {
            log.d("launch failed: " + e);
        }
    }

    private RawDeviceInfo readDeviceInfo() {
        RawDeviceInfo raw = null;
        try {
            raw = deviceInfo.read();
        } catch (Throwable e) {
            log.d("device info failed: " + e);
        }
        return raw != null ? raw : RawDeviceInfo.empty();
    }

    /** {@code appVersion}, with {@code +build} when a build is present. Null when there is no version. */
    static String versionString(RawDeviceInfo raw) {
        String v = raw.appVersion;
        if (v == null || v.isEmpty()) {
            return null;
        }
        String b = raw.appBuild;
        return (b == null || b.isEmpty()) ? v : v + "+" + b;
    }

    /** Dart {@code _resumeStoredSession}: ends a session left behind by a killed app, or resumes it. */
    private void resumeStoredSession(long now) {
        JSONObject s;
        synchronized (stateLock) {
            Object raw = state.opt("session");
            if (!(raw instanceof JSONObject)) {
                return;
            }
            s = (JSONObject) raw;
            putStateLocked("session", null);
        }
        String id = stringOf(s, "id");
        Long start = IsoTime.parseLenient(String.valueOf(s.opt("start")));
        Long last = IsoTime.parseLenient(String.valueOf(s.opt("lastActive")));
        if (id == null || start == null || last == null) {
            return;
        }
        if (now - last >= SESSION_TIMEOUT_MS) {
            JSONObject props = new JSONObject();
            put(props, "durationSec", (last - start) / 1000L);
            event("session_end", last, props, true, id, null);
        } else {
            sessionId = id;
            sessionStartMs = start;
        }
    }

    private void startSession(long now) {
        sessionId = "s_" + uuid.next().replace("-", "");
        sessionStartMs = now;
        event("session_start", now, null, true, null, null);
    }

    private void onBackgroundOnCore(long now) {
        backgroundedAtMs = now;
        String sid = sessionId;
        Long start = sessionStartMs;
        if (sid != null && start != null) {
            synchronized (stateLock) {
                JSONObject session = new JSONObject();
                put(session, "id", sid);
                put(session, "start", IsoTime.format(start));
                put(session, "lastActive", IsoTime.format(now));
                putStateLocked("session", session);
                saveStateLocked();
            }
        }
        flushAsync(false);
    }

    private void onForegroundOnCore() {
        drainOnCore(false);
        Long bg = backgroundedAtMs;
        if (bg == null) {
            return;
        }
        backgroundedAtMs = null;
        long now = clock.nowMillis();
        if (options.autocaptureLifecycle) {
            if (now - bg >= SESSION_TIMEOUT_MS && sessionId != null) {
                long start = sessionStartMs != null ? sessionStartMs : bg;
                JSONObject props = new JSONObject();
                put(props, "durationSec", (bg - start) / 1000L);
                event("session_end", bg, props, true, null, null);
                sessionId = null;
            }
            event("app_open", now, null, true, sessionId, null);
            if (sessionId == null) {
                startSession(now);
            }
        }
        ProfileTracker p = profile;
        if (p != null) {
            p.refresh();
        }
    }

    // --- core thread: notifications ---------------------------------------------------------------

    /** Dart {@code _drainNotifications}. Never throws. */
    private void drainOnCore(boolean launch) {
        try {
            PendingEventSource source = pendingEvents;
            String installId = installationId;
            if (source == null || installId == null) {
                return;
            }
            List<JSONObject> raw = source.drainPendingEvents();
            if (raw == null || raw.isEmpty()) {
                return;
            }

            Set<String> queuedIds = new HashSet<String>();
            for (JSONObject item : outbox.peek(outbox.count())) {
                if ("receipt".equals(item.opt("kind"))) {
                    queuedIds.add(String.valueOf(item.opt("messageId")));
                }
            }

            long now = clock.nowMillis();
            List<NotificationOpen> opens = new ArrayList<NotificationOpen>();
            boolean queued = false;
            for (JSONObject r : raw) {
                PendingEvent ev = PendingEventParser.parse(r, now);
                if (ev == null) {
                    log.d("dropped a pending notification event");
                    continue;
                }
                String messageId = UuidUtil.receiptMessageId(ev.nid, installId, ev.type, ev.actionId);
                if (seenReceiptIds.contains(messageId) || queuedIds.contains(messageId)) {
                    continue;
                }
                seenReceiptIds.add(messageId);
                enqueue(receiptItem(messageId, ev));
                queued = true;
                if (ev.isOpen()) {
                    opens.add(ev.toOpen());
                }
            }
            if (queued) {
                flushAsync(false);
            }
            if (launch && !opens.isEmpty()) {
                launchOpen = opens.get(opens.size() - 1);
            }
            for (NotificationOpen o : opens) {
                dispatchOpen(o);
            }
        } catch (Throwable e) {
            log.d("notification drain failed: " + e);
        }
    }

    private JSONObject receiptItem(String messageId, PendingEvent ev) {
        JSONObject item = new JSONObject();
        put(item, "messageId", messageId);
        put(item, "kind", "receipt");
        put(item, "ts", IsoTime.format(ev.atMillis));
        put(item, "nid", ev.nid);
        put(item, "type", ev.type);
        put(item, "origin", "push");
        if (ev.actionId != null) {
            put(item, "actionId", ev.actionId);
        }
        if (ev.metadata != null) {
            put(item, "m", ev.metadata);
        }
        return item;
    }

    private void dispatchOpen(NotificationOpen open) {
        for (OpenListener l : openListeners) {
            try {
                l.onOpened(open);
            } catch (Throwable e) {
                log.d("open listener failed: " + e);
            }
        }
    }

    // --- core thread: flush and timers ------------------------------------------------------------

    /** Runs a flush on the sync thread. Safe before start (does nothing). */
    private void flushAsync(final boolean force) {
        final SyncEngine e = engine;
        if (e == null) {
            return;
        }
        try {
            syncExecutor.execute(() -> {
                try {
                    e.flush(force);
                } catch (Throwable t) {
                    log.d("flush failed: " + t);
                }
            });
        } catch (Throwable t) {
            log.d("flush not scheduled: " + t);
        }
    }

    private void flushOnCore(final Runnable onDone) {
        final SyncEngine e = engine;
        Runnable task = () -> {
            try {
                if (e != null) {
                    e.flush(true);
                }
            } catch (Throwable t) {
                log.d("flush failed: " + t);
            }
            runQuietly(onDone, "flush callback");
        };
        try {
            syncExecutor.execute(task);
        } catch (Throwable t) {
            log.d("flush not scheduled: " + t);
            runQuietly(onDone, "flush callback");
        }
    }

    /** Re-arms the periodic flush through the timer factory. The core thread owns the timer handle. */
    private void armFlushTimer() {
        if (disposed) {
            return;
        }
        flushTimer = timers.schedule(options.flushIntervalMs, new Runnable() {
            @Override
            public void run() {
                flushAsync(false);
                onCore("flush timer", () -> armFlushTimer());
            }
        });
    }

    // --- state ------------------------------------------------------------------------------------

    /** Dart {@code _persist} for the profile: the tracker's persist callback. Holds the tracker monitor. */
    private void persistProfile(JSONObject p, String hash) {
        try {
            synchronized (stateLock) {
                putStateLocked("profile", copyOf(p));
                putStateLocked("profileHash", hash);
                saveStateLocked();
            }
        } catch (Throwable e) {
            log.d("profile persist failed: " + e);
        }
    }

    /** Copy of the stored profile, or null. */
    private JSONObject storedProfile() {
        synchronized (stateLock) {
            Object raw = state.opt("profile");
            return raw instanceof JSONObject ? copyOf((JSONObject) raw) : null;
        }
    }

    private String stateString(String key) {
        synchronized (stateLock) {
            return stringOf(state, key);
        }
    }

    /** Sets or removes a key. Must hold {@link #stateLock}. Never throws. */
    private void putStateLocked(String key, Object value) {
        try {
            if (value == null) {
                state.remove(key);
            } else {
                state.put(key, value);
            }
        } catch (Throwable e) {
            log.d("state update failed: " + e);
        }
    }

    /** Saves a deep copy of the state. Must hold {@link #stateLock}. Never throws. */
    private void saveStateLocked() {
        try {
            stateStore.save(copyOf(state));
        } catch (Throwable e) {
            log.d("state save failed: " + e);
        }
    }

    // --- posting ----------------------------------------------------------------------------------

    /** Posts {@code body} to the core executor. Failures are logged, never thrown. */
    private void onCore(final String what, final Runnable body) {
        try {
            coreExecutor.execute(() -> {
                try {
                    body.run();
                } catch (Throwable e) {
                    log.d(what + " failed: " + e);
                }
            });
        } catch (Throwable e) {
            log.d(what + " not scheduled: " + e);
        }
    }

    private void runQuietly(Runnable r, String what) {
        if (r == null) {
            return;
        }
        try {
            r.run();
        } catch (Throwable e) {
            log.d(what + " failed: " + e);
        }
    }

    // --- JSON helpers -----------------------------------------------------------------------------

    /** Sets a key, wrapping the checked JSON exception of Android's org.json. */
    private static void put(JSONObject target, String key, Object value) {
        try {
            target.put(key, value);
        } catch (Exception e) {
            throw new IllegalStateException("cannot encode " + key, e);
        }
    }

    /** A string value of {@code key}, or null when absent or not a string. */
    private static String stringOf(JSONObject obj, String key) {
        Object v = obj.opt(key);
        return v instanceof String ? (String) v : null;
    }

    /** Deep copy through the JSON text form; null when {@code source} is null or cannot be copied. */
    private static JSONObject copyOf(JSONObject source) {
        if (source == null) {
            return null;
        }
        try {
            return new JSONObject(source.toString());
        } catch (Exception e) {
            return null;
        }
    }

    /** Converts a map to a JSON object, keeping null values as JSON null. Null in, null out. */
    static JSONObject toJsonObject(Map<?, ?> map) {
        if (map == null) {
            return null;
        }
        JSONObject out = new JSONObject();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            put(out, String.valueOf(e.getKey()), toJsonValue(e.getValue()));
        }
        return out;
    }

    private static Object toJsonValue(Object v) {
        if (v == null) {
            return JSONObject.NULL;
        }
        if (v instanceof Map) {
            return toJsonObject((Map<?, ?>) v);
        }
        if (v instanceof List) {
            JSONArray arr = new JSONArray();
            for (Object x : (List<?>) v) {
                arr.put(toJsonValue(x));
            }
            return arr;
        }
        return v;
    }

    private static boolean equal(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }

    private static ThreadFactory daemonThreads(final String name) {
        return new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, name);
                t.setDaemon(true);
                return t;
            }
        };
    }
}
