package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** Port of the profile tests in Dart {@code core_test.dart} plus collector and hash checks. */
class ProfileTest {

    /** The raw device used by the M1 groups test (mirrors the Dart {@code FakeDeviceInfo}). */
    private static RawDeviceInfo m1Device(String notificationAuthorization, String timezone, int offset) {
        RawDeviceInfo.Builder b = new RawDeviceInfo.Builder();
        b.appId = "com.example.app";
        b.appVersion = "1.0.0";
        b.appBuild = "1";
        b.platform = "android";
        b.osVersion = "14";
        b.manufacturer = "Google";
        b.model = "Pixel";
        b.timezone = timezone;
        b.utcOffsetMinutes = offset;
        b.locales = Arrays.asList("en-GB");
        b.notificationAuthorization = notificationAuthorization;
        b.darkMode = Boolean.FALSE;
        b.textScale = 1.0;
        return b.build();
    }

    private static JSONObject obj(String json) throws Exception {
        return new JSONObject(json);
    }

    /** Top-level keys in sorted order. */
    private static List<String> sortedKeys(JSONObject o) {
        List<String> keys = new ArrayList<String>();
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            keys.add(it.next());
        }
        Collections.sort(keys);
        return keys;
    }

    @Test
    void profileHasTheM1Groups() throws Exception {
        JSONObject p = Profile.build(m1Device("authorized", "Europe/London", 0), null, null, "flutter");

        assertTrue(p.has("app"));
        assertTrue(p.has("device"));
        assertTrue(p.has("locale"));
        assertTrue(p.has("notifications"));
        assertTrue(p.has("push"));
        assertTrue(p.has("environment"));

        JSONObject app = p.getJSONObject("app");
        assertEquals("flutter", app.getString("sdkWrapper"));
        assertEquals("1.0.0", app.getString("appVersion"));
        assertEquals(SdkVersion.SDK, app.getString("sdkVersion"));

        assertEquals("android", p.getJSONObject("device").getString("platform"));

        JSONObject locale = p.getJSONObject("locale");
        assertEquals("Europe/London", locale.getString("timezone"));
        assertEquals("GB", locale.getString("region"));

        assertEquals("authorized", p.getJSONObject("notifications").getString("authorization"));
        assertEquals("{\"provider\":\"none\"}", p.getJSONObject("push").toString());
        assertEquals(false, p.getJSONObject("environment").getBoolean("darkMode"));
    }

    @Test
    void profileDeltaAndHashAreOrderIndependent() throws Exception {
        assertEquals(
                Profile.hash(obj("{\"a\":{\"x\":1,\"y\":2}}")),
                Profile.hash(obj("{\"a\":{\"y\":2,\"x\":1}}")));
        assertEquals(
                Profile.canonicalJson(obj("{\"b\":{\"y\":2}}")),
                Profile.canonicalJson(Profile.delta(
                        obj("{\"a\":{\"x\":1},\"b\":{\"y\":1}}"),
                        obj("{\"a\":{\"x\":1},\"b\":{\"y\":2}}"))));
        assertEquals(0, Profile.delta(obj("{\"a\":{\"x\":1}}"), obj("{\"a\":{\"x\":1}}")).length());
    }

    @Test
    void canonicalJsonSortsKeysAndEncodesScalars() throws Exception {
        JSONObject v = obj("{\"b\":1,\"a\":{\"d\":2,\"c\":true},\"s\":\"x\",\"n\":null,\"l\":[3,\"y\"]}");
        assertEquals(
                "{\"a\":{\"c\":true,\"d\":2},\"b\":1,\"l\":[3,\"y\"],\"n\":null,\"s\":\"x\"}",
                Profile.canonicalJson(v));
        assertEquals("null", Profile.canonicalJson(null));
        assertEquals("\"hi\"", Profile.canonicalJson("hi"));
        assertEquals("[1,2]", Profile.canonicalJson(new JSONArray("[1,2]")));
    }

    @Test
    void hashIsFnv1aOfCanonicalFormAsEightHexDigits() throws Exception {
        // FNV-1a 32 of the UTF-8 bytes of "{}", {"a":1} and {"app":{"sdkVersion":"0.1.0"}}, computed
        // independently with a reference implementation.
        assertEquals("5465b825", Profile.hash(new JSONObject()));
        assertEquals("8b9e4511", Profile.hash(obj("{\"a\":1}")));
        assertEquals("f4c6a825", Profile.hash(obj("{\"app\":{\"sdkVersion\":\"0.1.0\"}}")));
        assertTrue(Profile.hash(obj("{\"a\":1}")).matches("[0-9a-f]{8}"));
    }

    @Test
    void deltaReturnsWholeChangedGroupsOnly() throws Exception {
        JSONObject delta = Profile.delta(
                obj("{\"push\":{\"provider\":\"none\"},\"locale\":{\"timezone\":\"A\"}}"),
                obj("{\"push\":{\"provider\":\"fcm\",\"token\":\"t\"},\"locale\":{\"timezone\":\"A\"}}"));
        assertEquals(
                "{\"push\":{\"provider\":\"fcm\",\"token\":\"t\"}}",
                Profile.canonicalJson(delta));
        assertEquals(1, delta.length());
    }

    @Test
    void emptyStringsAndNullsAreOmittedAndEmptyGroupsDropped() throws Exception {
        JSONObject p = Profile.build(RawDeviceInfo.empty(), "", "", "android");

        assertEquals(Arrays.asList("app", "push"), sortedKeys(p));
        JSONObject app = p.getJSONObject("app");
        assertFalse(app.has("appId"));
        assertFalse(app.has("firstOpenAt"));
        assertEquals("android", app.getString("sdkWrapper"));
        assertEquals("{\"provider\":\"none\"}", p.getJSONObject("push").toString());
    }

    @Test
    void pushTokenSetsFcmProvider() throws Exception {
        JSONObject p = Profile.build(RawDeviceInfo.empty(), "tok-1", "2026-12-02T12:00:00.000Z", "android");
        assertEquals(
                "{\"provider\":\"fcm\",\"token\":\"tok-1\"}",
                Profile.canonicalJson(p.getJSONObject("push")));
        assertEquals("2026-12-02T12:00:00.000Z", p.getJSONObject("app").getString("firstOpenAt"));
    }

    @Test
    void localeRegionComesFromTheLastTwoLetterSubtag() throws Exception {
        RawDeviceInfo.Builder b = new RawDeviceInfo.Builder();
        b.locales = Arrays.asList("zh-Hant-tw", "en-US");
        JSONObject locale = Profile.build(b.build(), null, null, "android").getJSONObject("locale");
        assertEquals("zh-Hant-tw", locale.getString("locale"));
        assertEquals("TW", locale.getString("region"));
        assertEquals("en-US", locale.getJSONArray("languages").getString(1));

        RawDeviceInfo.Builder c = new RawDeviceInfo.Builder();
        c.locales = Arrays.asList("en-419");
        JSONObject numeric = Profile.build(c.build(), null, null, "android").getJSONObject("locale");
        assertFalse(numeric.has("region"));

        RawDeviceInfo.Builder d = new RawDeviceInfo.Builder();
        d.locales = Arrays.asList("en");
        JSONObject bare = Profile.build(d.build(), null, null, "android").getJSONObject("locale");
        assertFalse(bare.has("region"));
        assertEquals("en", bare.getString("locale"));
    }

    @Test
    void environmentValuesAreIncludedWhenPresent() throws Exception {
        RawDeviceInfo.Builder b = new RawDeviceInfo.Builder();
        b.darkMode = Boolean.TRUE;
        b.textScale = 1.5;
        JSONObject env = Profile.build(b.build(), null, null, "android").getJSONObject("environment");
        assertEquals(true, env.getBoolean("darkMode"));
        assertEquals(1.5, env.getDouble("textScale"), 0.0);
    }

    @Test
    void collectorBuildsFromTheSource() throws Exception {
        ProfileCollector collector = new ProfileCollector(
                () -> m1Device("denied", "Asia/Tokyo", 540), "android", null);
        JSONObject p = collector.collect(null, null);
        assertEquals("denied", p.getJSONObject("notifications").getString("authorization"));
        assertEquals("Asia/Tokyo", p.getJSONObject("locale").getString("timezone"));
    }

    @Test
    void collectorFallsBackToEmptyRawWhenTheSourceThrows() throws Exception {
        ProfileCollector collector = new ProfileCollector(() -> {
            throw new IllegalStateException("device info gone");
        }, "android", new AfLog(false));

        JSONObject p = collector.collect("tok", null);

        assertEquals(Arrays.asList("app", "push"), sortedKeys(p));
        assertEquals("fcm", p.getJSONObject("push").getString("provider"));
        assertEquals(SdkVersion.SDK, p.getJSONObject("app").getString("sdkVersion"));
    }
}
