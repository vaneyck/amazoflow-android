package com.amazoflow.sdk.core;

import org.json.JSONObject;

/**
 * Tracks what the server knows about this device. Port of the Dart {@code ProfileTracker}.
 *
 * <p>{@link #ensureRegistered()} sends {@code /devices} before the first batch, and again when the
 * hash changed since the last registration. {@link #refresh()} re-reads the device and enqueues a
 * {@code profile} delta when a group changed. State is guarded by the monitor; the registration network call runs outside it.
 */
public final class ProfileTracker {

    /** Receives a delta to enqueue as a {@code profile} item. */
    public interface DeltaSink {
        /**
         * @param delta the changed groups, as a {@code set} object
         */
        void enqueue(JSONObject delta);
    }

    /** Persists the profile and its hash into the state file. */
    public interface PersistSink {
        /**
         * @param profile the profile last registered or sent as a delta
         * @param hash    its {@link Profile#hash(JSONObject)}
         */
        void persist(JSONObject profile, String hash);
    }

    private final ProfileCollector collector;
    private final JSONObject initialSent;
    private final String initialHash;
    private final SyncApi api;
    private final DeltaSink enqueueDelta;
    private final PersistSink persist;
    private final AfLog log;

    private String pushToken;
    private String firstOpenAt;
    private JSONObject lastSent;
    private boolean registered;

    /**
     * @param collector    reads the current profile
     * @param initialSent  profile persisted from the last registration or delta; may be null
     * @param initialHash  hash of {@code initialSent}; may be null
     * @param api          sends {@code /devices}
     * @param enqueueDelta receives deltas
     * @param persist      receives the profile and hash after each change
     * @param pushToken    FCM token, or null
     * @param firstOpenAt  ISO-8601 first-open time, or null
     * @param log          debug logger; may be null
     */
    public ProfileTracker(ProfileCollector collector, JSONObject initialSent, String initialHash,
                          SyncApi api, DeltaSink enqueueDelta, PersistSink persist,
                          String pushToken, String firstOpenAt, AfLog log) {
        this.collector = collector;
        this.initialSent = initialSent;
        this.initialHash = initialHash;
        this.api = api;
        this.enqueueDelta = enqueueDelta;
        this.persist = persist;
        this.pushToken = pushToken;
        this.firstOpenAt = firstOpenAt;
        this.log = log == null ? new AfLog(false) : log;
        this.lastSent = initialSent;
    }

    /**
     * Registers the device when needed. A no-op after the first success.
     *
     * <p>Skips {@code /devices} when a previous profile exists and its hash equals the current one.
     * Counts a 400 as registered, so the SDK continues without the profile.
     *
     * @return the result of the call, or {@link SendStatus#OK} when no call was needed
     */
    public SendResult ensureRegistered() {
        JSONObject current;
        String hash;
        synchronized (this) {
            if (registered) {
                return SendResult.of(SendStatus.OK);
            }
            current = current();
            hash = Profile.hash(current);
            if (lastSent != null && hash.equals(initialHash)) {
                registered = true; // unchanged since the last registration
                return SendResult.of(SendStatus.OK);
            }
        }
        // Network I/O happens outside the monitor so refresh() and the setters never block on it.
        SendResult res = api.registerDevice(current);
        if (res.status == SendStatus.OK || res.status == SendStatus.BAD_REQUEST) {
            synchronized (this) {
                if (res.status == SendStatus.BAD_REQUEST) {
                    log.d("/devices rejected the profile (400); continuing without it");
                }
                registered = true;
                lastSent = current;
                persist.persist(current, hash);
            }
        }
        return res;
    }

    /**
     * Re-reads the device and enqueues a delta when something changed. Before registration it does
     * nothing, because registration reads the latest values.
     */
    public synchronized void refresh() {
        if (!registered || lastSent == null) {
            return;
        }
        JSONObject current = current();
        JSONObject delta = Profile.delta(lastSent, current);
        if (delta.length() == 0) {
            return;
        }
        lastSent = current;
        enqueueDelta.enqueue(delta);
        persist.persist(current, Profile.hash(current));
    }

    /**
     * @return the FCM token used for the next profile, or null
     */
    public synchronized String getPushToken() {
        return pushToken;
    }

    /**
     * @param token the FCM token, or null to clear it
     */
    public synchronized void setPushToken(String token) {
        this.pushToken = token;
    }

    /**
     * @param iso ISO-8601 first-open time, or null
     */
    public synchronized void setFirstOpenAt(String iso) {
        this.firstOpenAt = iso;
    }

    /**
     * @return true once the device is registered or the server answered 400
     */
    public synchronized boolean isRegistered() {
        return registered;
    }

    /**
     * @return the profile last registered or sent as a delta, or null
     */
    public synchronized JSONObject getLastSent() {
        return lastSent;
    }

    private JSONObject current() {
        return collector.collect(pushToken, firstOpenAt);
    }
}
