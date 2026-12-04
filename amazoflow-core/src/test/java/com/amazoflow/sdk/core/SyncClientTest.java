package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** Port of test/sync_client_test.dart, group "SyncClient requests", plus the gzip round trip test. */
class SyncClientTest {

    private static final String KEY = "pk_test_abcdefghijklmnopqrstuvwx";

    /** The Dart tests expect {@code sdk.wrapper} to be the Flutter wrapper. */
    static SyncClient clientFor(FakeTransport t, boolean gzip) {
        return new SyncClient("https://example.test", KEY, "inst-1", t, Clock.SYSTEM, gzip,
                SyncClient.DEFAULT_TIMEOUT_MS, "flutter", new AfLog(false));
    }

    static JSONObject eventItem(String id) {
        return OutboxTest.eventItem(id);
    }

    static List<JSONObject> oneItem(String id) {
        List<JSONObject> items = new ArrayList<JSONObject>();
        items.add(eventItem(id));
        return items;
    }

    /** A responder answer with an error body, as {@code jsonResponse({'error': 'x'}, code, h)}. */
    static HttpResult errorResponse(int code, java.util.Map<String, String> headers) {
        JSONObject body = new JSONObject();
        body.put("error", "x");
        return FakeTransport.jsonResponse(body, code, headers);
    }

    @Test
    void batchIsGzipEncodedWithTheContractHeaders() throws IOException {
        FakeTransport server = new FakeTransport();
        SendResult res = clientFor(server, true).sendBatch(oneItem("aaaaaaaa1"));
        assertEquals(SendStatus.OK, res.status);
        FakeTransport.Recorded r = server.batches().get(0);
        assertEquals("https://example.test/api/sdk/v1/batch", r.url);
        assertEquals("gzip", r.headers.get("Content-Encoding"));
        assertTrue(r.headers.get("Content-Type").startsWith("application/json"));
        assertEquals("Bearer " + KEY, r.headers.get("Authorization"));
        assertEquals("inst-1", r.headers.get("X-AF-Installation"));
        byte[] raw = r.rawBody();
        assertEquals(0x1f, raw[0] & 0xff); // gzip magic
        assertEquals(0x8b, raw[1] & 0xff);
        JSONObject json = r.json();
        assertEquals("inst-1", json.getString("installationId"));
        assertEquals("0.1.0", json.getJSONObject("sdk").getString("v"));
        assertEquals("flutter", json.getJSONObject("sdk").getString("wrapper"));
        assertTrue(json.get("sentAt") instanceof String);
        assertEquals("aaaaaaaa1", r.items().get(0).getString("messageId"));
    }

    @Test
    void batchCanBeSentWithoutGzip() throws IOException {
        FakeTransport server = new FakeTransport();
        clientFor(server, false).sendBatch(oneItem("aaaaaaaa1"));
        FakeTransport.Recorded r = server.batches().get(0);
        assertFalse(r.headers.containsKey("Content-Encoding"));
        assertEquals(1, r.items().size());
    }

    @Test
    void devicesPostsProfileAndAccepts201() throws IOException {
        FakeTransport server = new FakeTransport();
        JSONObject profile = new JSONObject();
        profile.put("app", new JSONObject().put("appId", "a"));
        SendResult res = clientFor(server, true).registerDevice(profile);
        assertEquals(SendStatus.OK, res.status);
        assertEquals(201, res.httpStatus.intValue());
        FakeTransport.Recorded d = server.devices().get(0);
        JSONObject json = d.json();
        assertEquals(1, json.length());
        assertEquals("a", json.getJSONObject("profile").getJSONObject("app").getString("appId"));
        assertTrue(d.headers.get("Authorization").startsWith("Bearer "));
        assertFalse(d.headers.containsKey("Content-Encoding"));
    }

    @Test
    void parsesPerItemResults() {
        FakeTransport server = new FakeTransport((r, i) -> {
            JSONArray results = new JSONArray();
            results.put(new JSONObject().put("i", 0).put("status", "ok"));
            results.put(new JSONObject().put("i", 1).put("status", "duplicate"));
            results.put(new JSONObject().put("i", 2).put("status", "rejected").put("code", "invalid"));
            results.put(new JSONObject().put("i", 3).put("status", "retry"));
            return FakeTransport.jsonResponse(new JSONObject().put("results", results), 200,
                    FakeTransport.noHeaders());
        });
        List<JSONObject> items = new ArrayList<JSONObject>();
        for (int i = 0; i < 4; i++) {
            items.add(eventItem("aaaaaaa" + i));
        }
        SendResult res = clientFor(server, true).sendBatch(items);
        assertEquals(4, res.results.size());
        assertEquals(ItemStatus.OK, res.results.get(0).status);
        assertEquals(ItemStatus.DUPLICATE, res.results.get(1).status);
        assertEquals(ItemStatus.REJECTED, res.results.get(2).status);
        assertEquals(ItemStatus.RETRY, res.results.get(3).status);
        assertEquals("invalid", res.results.get(2).code);
    }

    @Test
    void mapsHttpFailures() {
        assertEquals(SendStatus.UNAUTHORIZED, failureOf(401, null).status);
        assertEquals(SendStatus.TOO_LARGE, failureOf(413, null).status);
        assertEquals(SendStatus.BAD_REQUEST, failureOf(400, null).status);
        assertEquals(SendStatus.RETRY, failureOf(503, null).status);
        SendResult r429 = failureOf(429, FakeTransport.header("retry-after", "42"));
        assertEquals(SendStatus.RETRY, r429.status);
        assertEquals(Long.valueOf(42000L), r429.retryAfterMs);
    }

    /** Sends one item to a server answering with the given error status. */
    private static SendResult failureOf(int code, java.util.Map<String, String> headers) {
        FakeTransport server = new FakeTransport((r, i) -> errorResponse(code, headers == null
                ? FakeTransport.noHeaders() : headers));
        return clientFor(server, true).sendBatch(oneItem("aaaaaaaa1"));
    }

    @Test
    void networkErrorsAreRetryable() {
        FakeTransport server = new FakeTransport((r, i) -> {
            throw new IOException("offline");
        });
        SyncClient c = new SyncClient("https://example.test", "k", "i", server, Clock.SYSTEM, true,
                SyncClient.DEFAULT_TIMEOUT_MS, "flutter", new AfLog(false));
        assertEquals(SendStatus.RETRY, c.sendBatch(oneItem("aaaaaaaa1")).status);
    }

    @Test
    void batchBodyRoundTripsThroughGzip() throws IOException {
        byte[] raw = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);
        byte[] zipped = SyncClient.gzipBytes(raw);
        assertEquals("{\"a\":1}", new String(FakeTransport.gunzip(zipped), StandardCharsets.UTF_8));
    }

    @Test
    void gzippedBatchBodyIsValidGzipWithTrailer() throws IOException {
        // Extra: the gzip trailer carries ISIZE, the length of the uncompressed body.
        byte[] raw = "{\"items\":[]}".getBytes(StandardCharsets.UTF_8);
        byte[] zipped = SyncClient.gzipBytes(raw);
        int isize = (zipped[zipped.length - 4] & 0xff)
                | (zipped[zipped.length - 3] & 0xff) << 8
                | (zipped[zipped.length - 2] & 0xff) << 16
                | (zipped[zipped.length - 1] & 0xff) << 24;
        assertEquals(raw.length, isize);
    }

    @Test
    void parseResultsSkipsMalformedEntries() {
        JSONObject body = new JSONObject();
        JSONArray results = new JSONArray(Arrays.asList(
                new JSONObject().put("i", 0).put("status", "ok"),
                "not an object",
                new JSONObject().put("status", "ok"),
                new JSONObject().put("i", 1.0).put("status", "ok")));
        body.put("results", results);
        List<ItemResult> parsed = SyncClient.parseResults(body);
        assertEquals(1, parsed.size());
        assertEquals(0, parsed.get(0).index);
        assertNull(parsed.get(0).code);
        assertNotNull(parsed.get(0).status);
    }
}
