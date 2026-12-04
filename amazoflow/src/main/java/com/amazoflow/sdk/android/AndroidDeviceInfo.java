package com.amazoflow.sdk.android;

import android.Manifest;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.LocaleList;

import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.amazoflow.sdk.core.DeviceInfoSource;
import com.amazoflow.sdk.core.RawDeviceInfo;

import java.util.TimeZone;

/**
 * Device facts for the profile, as the Dart {@code PlatformDeviceInfoSource} collects them. Each group of facts
 * is read on its own, so one failure leaves the others. Never throws.
 */
public final class AndroidDeviceInfo implements DeviceInfoSource {

    private static final String PLATFORM = "android";
    private static final String AUTHORIZED = "authorized";
    private static final String DENIED = "denied";
    private static final int MS_PER_MINUTE = 60000;

    private final Context context;

    /**
     * @param context an application context
     */
    public AndroidDeviceInfo(Context context) {
        this.context = context;
    }

    @Override
    public RawDeviceInfo read() {
        RawDeviceInfo.Builder b = new RawDeviceInfo.Builder();
        b.platform = PLATFORM;
        try {
            readApp(b);
        } catch (Throwable ignored) {
            // Leave the app fields null.
        }
        try {
            readDevice(b);
        } catch (Throwable ignored) {
            // Leave the device fields null.
        }
        try {
            readTimezone(b);
        } catch (Throwable ignored) {
            // Leave the timezone fields null.
        }
        try {
            readConfiguration(b);
        } catch (Throwable ignored) {
            // Leave the locale, dark mode and text scale unset.
        }
        try {
            b.notificationAuthorization = authorization();
        } catch (Throwable ignored) {
            // Leave the authorization unset.
        }
        return b.build();
    }

    private void readApp(RawDeviceInfo.Builder b) throws Exception {
        String pkg = context.getPackageName();
        PackageInfo info = context.getPackageManager().getPackageInfo(pkg, 0);
        b.appId = pkg;
        b.appVersion = info.versionName;
        b.appBuild = buildNumber(info);
    }

    /** The build number as package_info_plus reports it: the version code. */
    @SuppressWarnings("deprecation")
    private static String buildNumber(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return longBuildNumber(info);
        }
        return String.valueOf(info.versionCode);
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static String longBuildNumber(PackageInfo info) {
        return String.valueOf(info.getLongVersionCode());
    }

    private static void readDevice(RawDeviceInfo.Builder b) {
        b.osVersion = Build.VERSION.RELEASE;
        b.manufacturer = Build.MANUFACTURER;
        b.model = Build.MODEL;
    }

    private static void readTimezone(RawDeviceInfo.Builder b) {
        TimeZone tz = TimeZone.getDefault();
        b.timezone = tz.getID();
        b.utcOffsetMinutes = tz.getOffset(System.currentTimeMillis()) / MS_PER_MINUTE;
    }

    private void readConfiguration(RawDeviceInfo.Builder b) {
        Configuration cfg = context.getResources().getConfiguration();
        b.darkMode = (cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        b.textScale = (double) cfg.fontScale;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            readLocales(b, cfg);
        } else {
            readLegacyLocale(b, cfg);
        }
    }

    @TargetApi(Build.VERSION_CODES.N)
    private static void readLocales(RawDeviceInfo.Builder b, Configuration cfg) {
        LocaleList list = cfg.getLocales();
        for (int i = 0; i < list.size(); i++) {
            b.locales.add(list.get(i).toLanguageTag());
        }
    }

    @SuppressWarnings("deprecation")
    private static void readLegacyLocale(RawDeviceInfo.Builder b, Configuration cfg) {
        if (cfg.locale != null) {
            b.locales.add(cfg.locale.toLanguageTag());
        }
    }

    /**
     * Notifications as the Dart source reports them. Android has no way to tell "never asked" from "denied" without
     * an Activity, so a missing POST_NOTIFICATIONS grant reads as denied.
     */
    private String authorization() {
        boolean enabled = NotificationManagerCompat.from(context).areNotificationsEnabled();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return DENIED;
        }
        return enabled ? AUTHORIZED : DENIED;
    }
}
