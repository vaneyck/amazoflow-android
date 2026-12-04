package com.amazoflow.sdk.core;

import org.json.JSONObject;

/**
 * Reads the device and builds a profile. Port of the Dart {@code ProfileCollector}. Never throws: a
 * failing {@link DeviceInfoSource} yields {@link RawDeviceInfo#empty()}.
 */
public final class ProfileCollector {

    private final DeviceInfoSource source;
    private final String sdkWrapper;
    private final AfLog log;

    /**
     * @param source     reads the device facts
     * @param sdkWrapper value for {@code app.sdkWrapper}
     * @param log        debug logger; may be null
     */
    public ProfileCollector(DeviceInfoSource source, String sdkWrapper, AfLog log) {
        this.source = source;
        this.sdkWrapper = sdkWrapper;
        this.log = log == null ? new AfLog(false) : log;
    }

    /**
     * Reads the device and builds the profile.
     *
     * @param pushToken   FCM token, or null
     * @param firstOpenAt ISO-8601 first-open time, or null
     * @return the profile
     */
    public JSONObject collect(String pushToken, String firstOpenAt) {
        RawDeviceInfo raw;
        try {
            raw = source.read();
        } catch (RuntimeException e) {
            log.d("device info failed: " + e);
            raw = null;
        }
        if (raw == null) {
            raw = RawDeviceInfo.empty();
        }
        return Profile.build(raw, pushToken, firstOpenAt, sdkWrapper);
    }
}
