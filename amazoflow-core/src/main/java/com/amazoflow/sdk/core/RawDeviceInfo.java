package com.amazoflow.sdk.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Raw facts about the app and the device. Every field is optional. */
public final class RawDeviceInfo {
    public final String appId;
    public final String appVersion;
    public final String appBuild;
    /** {@code ios} or {@code android}. */
    public final String platform;
    public final String osVersion;
    public final String manufacturer;
    public final String model;
    /** IANA zone id. */
    public final String timezone;
    public final Integer utcOffsetMinutes;
    /** BCP 47 tags, most preferred first, e.g. {@code en-US}. */
    public final List<String> locales;
    /** {@code notDetermined|denied|provisional|authorized|ephemeral}. */
    public final String notificationAuthorization;
    public final Boolean darkMode;
    public final Double textScale;

    private RawDeviceInfo(Builder b) {
        appId = b.appId;
        appVersion = b.appVersion;
        appBuild = b.appBuild;
        platform = b.platform;
        osVersion = b.osVersion;
        manufacturer = b.manufacturer;
        model = b.model;
        timezone = b.timezone;
        utcOffsetMinutes = b.utcOffsetMinutes;
        locales = Collections.unmodifiableList(new ArrayList<>(b.locales));
        notificationAuthorization = b.notificationAuthorization;
        darkMode = b.darkMode;
        textScale = b.textScale;
    }

    /** All fields null, no locales. */
    public static RawDeviceInfo empty() {
        return new Builder().build();
    }

    public static final class Builder {
        public String appId;
        public String appVersion;
        public String appBuild;
        public String platform;
        public String osVersion;
        public String manufacturer;
        public String model;
        public String timezone;
        public Integer utcOffsetMinutes;
        public List<String> locales = new ArrayList<>();
        public String notificationAuthorization;
        public Boolean darkMode;
        public Double textScale;

        public RawDeviceInfo build() {
            return new RawDeviceInfo(this);
        }
    }
}
