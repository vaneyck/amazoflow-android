package com.amazoflow.sdk.core;

import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.Map;

import org.json.JSONObject;

/**
 * Fetches {@code GET /config} with {@code If-None-Match} and keeps the last body and ETag in a
 * {@link StateStore} under {@link #STATE_KEY}. Port of the Dart {@code ConfigClient}.
 *
 * <p>Offline, on errors and on 304 it serves the cache. Never throws; {@link #fetch()} returns null only
 * when nothing is cached. Blocking: call it on the sync thread.
 */
public final class ConfigClient {

    /** Key under which the {@code /config} body and ETag are kept in the state store. */
    public static final String STATE_KEY = "remoteConfig";

    /** Timeout used by the convenience constructor. */
    public static final int DEFAULT_TIMEOUT_MS = 10000;

    private static final Charset UTF_8 = Charset.forName("UTF-8");

    private final String host;
    private final String publishableKey;
    private final String installationId;
    private final StateStore store;
    private final DeepLinkAllowlist deepLinkAllowlist;
    private final HttpTransport transport;
    private final int timeoutMs;
    private final AfLog log;

    private volatile RemoteConfig current;

    /** The cached body and ETag. */
    private static final class CachedConfig {
        final String etag;
        final RemoteConfig config;

        CachedConfig(String etag, RemoteConfig config) {
            this.etag = etag;
            this.config = config;
        }
    }

    /**
     * @param host                 base host, with or without a trailing slash
     * @param publishableKey       sent as {@code Authorization: Bearer}
     * @param installationId       sent as {@code X-AF-Installation}
     * @param store                holds the cached body and ETag
     * @param deepLinkAllowlist    host override that replaces the cached allowlist; may be null
     * @param transport            performs the request
     * @param timeoutMs            request timeout in milliseconds
     * @param log                  debug logger; may be null
     */
    public ConfigClient(String host, String publishableKey, String installationId, StateStore store,
                        DeepLinkAllowlist deepLinkAllowlist, HttpTransport transport, int timeoutMs,
                        AfLog log) {
        this.host = host;
        this.publishableKey = publishableKey;
        this.installationId = installationId;
        this.store = store;
        this.deepLinkAllowlist = deepLinkAllowlist;
        this.transport = transport;
        this.timeoutMs = timeoutMs;
        this.log = log == null ? new AfLog(false) : log;
    }

    /**
     * As the full constructor, with a 10000 ms timeout.
     *
     * @param host              base host
     * @param publishableKey    sent as {@code Authorization: Bearer}
     * @param installationId    sent as {@code X-AF-Installation}
     * @param store             holds the cached body and ETag
     * @param deepLinkAllowlist host override; may be null
     * @param transport         performs the request
     * @param log               debug logger; may be null
     */
    public ConfigClient(String host, String publishableKey, String installationId, StateStore store,
                        DeepLinkAllowlist deepLinkAllowlist, HttpTransport transport, AfLog log) {
        this(host, publishableKey, installationId, store, deepLinkAllowlist, transport, DEFAULT_TIMEOUT_MS, log);
    }

    /**
     * Serves the cached config without touching the network.
     *
     * @return the cached config, or the one already served; null when nothing is known
     */
    public RemoteConfig loadCached() {
        CachedConfig cached = readCache();
        if (cached != null) {
            current = cached.config;
        }
        return current;
    }

    /**
     * Fetches {@code /config}. Returns the new config on 200, the cached one on 304, and the cached one on
     * any failure (network error, timeout, non-200, malformed body). Returns null only when nothing is
     * cached.
     *
     * @return the config to use, or null
     */
    public RemoteConfig fetch() {
        CachedConfig cached = readCache();

        HttpResult res;
        try {
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("Authorization", "Bearer " + publishableKey);
            headers.put("X-AF-Installation", installationId);
            if (cached != null && cached.etag != null) {
                headers.put("If-None-Match", cached.etag);
            }
            res = transport.send(new HttpRequest("GET", uri("/config"), headers, null, timeoutMs));
        } catch (Exception e) {
            log.d("GET /config failed: " + e);
            return serveCached(cached);
        }

        if (res == null) {
            log.d("GET /config returned no result");
            return serveCached(cached);
        }
        if (res.status == 304) {
            if (cached != null) {
                return set(cached.config);
            }
            log.d("GET /config 304 without a cached body");
            return serveCached(cached);
        }
        if (res.status != 200) {
            log.d("GET /config -> " + res.status);
            return serveCached(cached);
        }

        JSONObject body;
        try {
            body = new JSONObject(new String(res.body == null ? new byte[0] : res.body, UTF_8));
        } catch (Exception e) {
            log.d("GET /config body unreadable: " + e);
            return serveCached(cached);
        }

        RemoteConfig config = RemoteConfig.fromJson(body);
        writeCache(headerValue(res.headers, "etag"), body);
        return set(config);
    }

    /**
     * @return the config last served by {@link #fetch()} or {@link #loadCached()}, or null
     */
    public RemoteConfig current() {
        return current;
    }

    /**
     * The allowlist in force: the host override if set, else the cached {@code /config.deepLinks}.
     *
     * @return the allowlist, or null while no config is known
     */
    public DeepLinkAllowlist deepLinks() {
        if (deepLinkAllowlist != null) {
            return deepLinkAllowlist;
        }
        RemoteConfig c = current;
        return c == null ? null : c.deepLinks;
    }

    /**
     * @return {@code /config.app}, or null while no config is known
     */
    public RemoteConfig.AppInfo app() {
        RemoteConfig c = current;
        return c == null ? null : c.app;
    }

    private String uri(String path) {
        String base = host.endsWith("/") ? host.substring(0, host.length() - 1) : host;
        return base + "/api/sdk/v1" + path;
    }

    private RemoteConfig set(RemoteConfig config) {
        current = config;
        return config;
    }

    private RemoteConfig serveCached(CachedConfig cached) {
        if (cached == null) {
            return current;
        }
        return set(cached.config);
    }

    private CachedConfig readCache() {
        try {
            JSONObject state = store.load();
            Object raw = state.opt(STATE_KEY);
            if (!(raw instanceof JSONObject)) {
                return null;
            }
            JSONObject entry = (JSONObject) raw;
            Object body = entry.opt("body");
            if (!(body instanceof JSONObject)) {
                return null;
            }
            Object etag = entry.opt("etag");
            return new CachedConfig(
                    etag instanceof String ? (String) etag : null,
                    RemoteConfig.fromJson((JSONObject) body));
        } catch (Exception e) {
            log.d("config cache unreadable: " + e);
            return null;
        }
    }

    private void writeCache(String etag, JSONObject body) {
        try {
            JSONObject state = store.load();
            JSONObject entry = new JSONObject();
            entry.put("etag", etag == null ? JSONObject.NULL : etag);
            entry.put("body", body);
            state.put(STATE_KEY, entry);
            store.save(state);
        } catch (Exception e) {
            log.d("config cache not saved: " + e);
        }
    }

    /** Case-insensitive header lookup. */
    private static String headerValue(Map<String, String> headers, String name) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }
}
