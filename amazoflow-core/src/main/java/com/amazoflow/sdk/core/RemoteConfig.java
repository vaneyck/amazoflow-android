package com.amazoflow.sdk.core;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/** A parsed {@code GET /config} body (contract section 7). Port of the Dart {@code RemoteConfig}. */
public final class RemoteConfig {

    /** App identity from {@code /config.app}. */
    public static final class AppInfo {
        /** The app id. */
        public final String id;
        /** The display name. */
        public final String name;
        /** The iOS bundle id, or null. */
        public final String iosBundleId;
        /** The Android package name, or null. */
        public final String androidPackage;

        /**
         * @param id             the app id
         * @param name           the display name
         * @param iosBundleId    the iOS bundle id, or null
         * @param androidPackage the Android package name, or null
         */
        public AppInfo(String id, String name, String iosBundleId, String androidPackage) {
            this.id = id;
            this.name = name;
            this.iosBundleId = iosBundleId;
            this.androidPackage = androidPackage;
        }
    }

    /** Allowlist from {@code /config.deepLinks}; empty when absent. */
    public final DeepLinkAllowlist deepLinks;

    /** The app identity, or null when absent or malformed. */
    public final AppInfo app;

    /** The full decoded body. */
    public final JSONObject raw;

    /**
     * @param deepLinks the allowlist
     * @param app       the app identity, or null
     * @param raw       the decoded body
     */
    public RemoteConfig(DeepLinkAllowlist deepLinks, AppInfo app, JSONObject raw) {
        this.deepLinks = deepLinks;
        this.app = app;
        this.raw = raw;
    }

    /**
     * Parses a {@code /config} body. An absent {@code deepLinks} block allows nothing. Entries of the wrong
     * type are ignored; a non-string {@code iosBundleId} or {@code androidPackage} reads as absent.
     *
     * @param json the decoded body
     * @return the parsed config
     */
    public static RemoteConfig fromJson(JSONObject json) {
        Object links = json.opt("deepLinks");
        JSONObject linkObj = links instanceof JSONObject ? (JSONObject) links : null;
        DeepLinkAllowlist allowlist = new DeepLinkAllowlist(
                strings(linkObj == null ? null : linkObj.opt("domains")),
                strings(linkObj == null ? null : linkObj.opt("schemes")));

        AppInfo app = null;
        Object appValue = json.opt("app");
        if (appValue instanceof JSONObject) {
            JSONObject a = (JSONObject) appValue;
            if (a.opt("id") instanceof String && a.opt("name") instanceof String) {
                app = new AppInfo(
                        (String) a.opt("id"),
                        (String) a.opt("name"),
                        optString(a, "iosBundleId"),
                        optString(a, "androidPackage"));
            }
        }
        return new RemoteConfig(allowlist, app, json);
    }

    private static List<String> strings(Object value) {
        List<String> out = new ArrayList<String>();
        if (value instanceof JSONArray) {
            JSONArray arr = (JSONArray) value;
            for (int i = 0; i < arr.length(); i++) {
                Object v = arr.opt(i);
                if (v instanceof String) out.add((String) v);
            }
        }
        return out;
    }

    private static String optString(JSONObject obj, String key) {
        Object v = obj.opt(key);
        return v instanceof String ? (String) v : null;
    }
}
