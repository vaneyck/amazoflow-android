package com.amazoflow.sdk.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * HTTP client for the AmazoFlow SDK wire API. Port of the Dart {@code SyncClient} in
 * {@code sync_client.dart}. Blocking; called on the sync thread. Never throws: every failure is
 * mapped to a {@link SendResult}.
 */
public final class SyncClient implements SyncApi {

    /** Default request timeout in milliseconds (Dart: 30 s). */
    public static final int DEFAULT_TIMEOUT_MS = 30000;

    /** Default wrapper name for the Android SDK ({@code sdk.wrapper}). */
    public static final String DEFAULT_WRAPPER = "android";

    private static final String API_PREFIX = "/api/sdk/v1";

    private final String baseUrl;
    private final String publishableKey;
    private final String installationId;
    private final HttpTransport transport;
    private final Clock clock;
    private final boolean gzip;
    private final int timeoutMs;
    private final String sdkWrapper;
    private final AfLog log;

    /**
     * @param host base host, for example {@code https://amazoflow.com}; one trailing slash is removed
     * @param publishableKey the publishable key, sent as {@code Authorization: Bearer}
     * @param installationId the installation id, sent as {@code X-AF-Installation}
     * @param transport the blocking HTTP transport
     * @param clock source of {@code sentAt}; null means the system clock
     * @param gzip whether {@code /batch} bodies are gzip encoded
     * @param timeoutMs request timeout in milliseconds
     * @param sdkWrapper value of {@code sdk.wrapper}
     * @param log debug logger; null means a disabled logger
     */
    public SyncClient(String host, String publishableKey, String installationId, HttpTransport transport,
                      Clock clock, boolean gzip, int timeoutMs, String sdkWrapper, AfLog log) {
        this.baseUrl = stripOneTrailingSlash(host) + API_PREFIX;
        this.publishableKey = publishableKey;
        this.installationId = installationId;
        this.transport = transport;
        this.clock = clock != null ? clock : Clock.SYSTEM;
        this.gzip = gzip;
        this.timeoutMs = timeoutMs;
        this.sdkWrapper = sdkWrapper;
        this.log = log != null ? log : new AfLog(false);
    }

    /**
     * Convenience constructor: gzip on, 30 s timeout, wrapper {@code android}.
     *
     * @param host base host
     * @param publishableKey the publishable key
     * @param installationId the installation id
     * @param transport the blocking HTTP transport
     * @param clock source of {@code sentAt}; null means the system clock
     * @param log debug logger; null means a disabled logger
     */
    public SyncClient(String host, String publishableKey, String installationId, HttpTransport transport,
                      Clock clock, AfLog log) {
        this(host, publishableKey, installationId, transport, clock, true, DEFAULT_TIMEOUT_MS,
                DEFAULT_WRAPPER, log);
    }

    /**
     * POST {@code /devices} with {@code {"profile": profile}}, never gzipped.
     *
     * @param profile the profile object; null is sent as JSON null
     * @return the mapped result
     */
    @Override
    public SendResult registerDevice(JSONObject profile) {
        byte[] body;
        try {
            JSONObject payload = new JSONObject();
            payload.put("profile", profile != null ? profile : JSONObject.NULL);
            body = payload.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.d("POST /devices could not encode the body: " + e);
            return SendResult.of(SendStatus.RETRY);
        }
        return post("/devices", body, false);
    }

    /**
     * POST {@code /batch}. Gzipped when the client was built with gzip on. On success the per-item
     * results are parsed into {@link SendResult#results}.
     *
     * @param items the wire items, in order
     * @return the mapped result
     */
    @Override
    public SendResult sendBatch(List<JSONObject> items) {
        byte[] body;
        try {
            JSONArray array = new JSONArray();
            if (items != null) {
                for (JSONObject item : items) {
                    array.put(item);
                }
            }
            JSONObject sdk = new JSONObject();
            sdk.put("v", SdkVersion.SDK);
            sdk.put("wrapper", sdkWrapper);
            JSONObject payload = new JSONObject();
            payload.put("sentAt", IsoTime.format(clock.nowMillis()));
            payload.put("installationId", installationId);
            payload.put("sdk", sdk);
            payload.put("items", array);
            byte[] raw = payload.toString().getBytes(StandardCharsets.UTF_8);
            body = gzip ? gzipBytes(raw) : raw;
        } catch (Exception e) {
            log.d("POST /batch could not encode the body: " + e);
            return SendResult.of(SendStatus.RETRY);
        }
        SendResult result = post("/batch", body, gzip);
        if (result.status != SendStatus.OK) {
            return result;
        }
        return new SendResult(SendStatus.OK, result.httpStatus, parseResults(result.body), null, result.body);
    }

    /** Performs one POST and maps the outcome exactly as Dart {@code _post}. */
    private SendResult post(String path, byte[] body, boolean gzipped) {
        HttpResult res;
        try {
            res = transport.send(new HttpRequest("POST", baseUrl + path, headers(gzipped), body, timeoutMs));
        } catch (IOException e) {
            log.d("POST " + path + " failed: " + e);
            return SendResult.of(SendStatus.RETRY);
        } catch (RuntimeException e) {
            // Dart catches everything here; the client must never throw.
            log.d("POST " + path + " failed: " + e);
            return SendResult.of(SendStatus.RETRY);
        }
        if (res == null) {
            log.d("POST " + path + " failed: no response");
            return SendResult.of(SendStatus.RETRY);
        }
        int code = res.status;
        JSONObject json = decodeObject(res.body);
        Long retryAfter = Backoff.parseRetryAfter(header(res.headers, "retry-after"), clock.nowMillis());

        if (code >= 200 && code < 300) {
            return new SendResult(SendStatus.OK, code, null, null, json);
        }
        Object error = json != null ? json.opt("error") : null;
        log.d("POST " + path + " -> " + code + " " + (error != null ? String.valueOf(error) : ""));

        SendStatus status;
        if (code == 401) {
            status = SendStatus.UNAUTHORIZED;
        } else if (code == 413) {
            status = SendStatus.TOO_LARGE;
        } else if (code == 400) {
            status = SendStatus.BAD_REQUEST;
        } else {
            status = SendStatus.RETRY;
        }
        return new SendResult(status, code, null, retryAfter, json);
    }

    /** Request headers, as in Dart {@code _headers}. */
    private Map<String, String> headers(boolean gzipped) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Authorization", "Bearer " + publishableKey);
        h.put("X-AF-Installation", installationId);
        h.put("Content-Type", "application/json");
        if (gzipped) {
            h.put("Content-Encoding", "gzip");
        }
        return h;
    }

    /** Parses the {@code results} array as Dart {@code _parseResults}. Malformed entries are skipped. */
    static List<ItemResult> parseResults(JSONObject body) {
        if (body == null) {
            return Collections.emptyList();
        }
        Object raw = body.opt("results");
        if (!(raw instanceof JSONArray)) {
            return Collections.emptyList();
        }
        JSONArray array = (JSONArray) raw;
        List<ItemResult> out = new ArrayList<ItemResult>();
        for (int k = 0; k < array.length(); k++) {
            Object entry = array.opt(k);
            if (!(entry instanceof JSONObject)) {
                continue;
            }
            JSONObject r = (JSONObject) entry;
            Object index = r.opt("i");
            if (!(index instanceof Integer)) {
                continue;
            }
            Object status = r.opt("status");
            ItemStatus itemStatus;
            if ("ok".equals(status)) {
                itemStatus = ItemStatus.OK;
            } else if ("duplicate".equals(status)) {
                itemStatus = ItemStatus.DUPLICATE;
            } else if ("rejected".equals(status)) {
                itemStatus = ItemStatus.REJECTED;
            } else {
                itemStatus = ItemStatus.RETRY;
            }
            Object code = r.opt("code");
            out.add(new ItemResult((Integer) index, itemStatus, code instanceof String ? (String) code : null));
        }
        return out;
    }

    /** Decodes a JSON object body as UTF-8; null when the body is not a JSON object. */
    static JSONObject decodeObject(byte[] body) {
        if (body == null) {
            return null;
        }
        try {
            return new JSONObject(new String(body, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    /** Gzip-compresses bytes into a standard gzip stream. */
    static byte[] gzipBytes(byte[] raw) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(bos);
        try {
            gz.write(raw);
        } finally {
            gz.close();
        }
        return bos.toByteArray();
    }

    /** Looks up a lower-case header name in a response header map; null when absent. */
    private static String header(Map<String, String> headers, String name) {
        return headers == null ? null : headers.get(name);
    }

    private static String stripOneTrailingSlash(String host) {
        if (host == null) {
            return "";
        }
        return host.endsWith("/") ? host.substring(0, host.length() - 1) : host;
    }
}
