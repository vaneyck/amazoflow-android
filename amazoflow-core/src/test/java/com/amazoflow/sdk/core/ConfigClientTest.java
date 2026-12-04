package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** Port of Dart {@code config_client_test.dart}: every test, same inputs and expected values. */
class ConfigClientTest {

    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final String PUBLISHABLE_KEY = "pk_test_abcdefghijklmnopqrstuvwx";

    /** The {@code /config} body used by most tests. */
    private static JSONObject body() throws Exception {
        JSONObject deepLinks = new JSONObject();
        deepLinks.put("domains", new org.json.JSONArray(Arrays.asList("hidetheword.app")));
        deepLinks.put("schemes", new org.json.JSONArray(Arrays.asList("htw")));
        JSONObject app = new JSONObject();
        app.put("id", "app_htw");
        app.put("name", "Hide the Word");
        app.put("iosBundleId", "app.hidetheword.ios");
        app.put("androidPackage", "app.hidetheword.android");
        JSONObject b = new JSONObject();
        b.put("configVersion", "m2-1");
        b.put("deepLinks", deepLinks);
        b.put("app", app);
        return b;
    }

    private static String canon(JSONObject o) {
        return Profile.canonicalJson(o);
    }

    private static HttpResult result(int status, Map<String, String> headers, String text) {
        return new HttpResult(status, headers, text.getBytes(UTF_8));
    }

    private static HttpResult ok(String etag) throws Exception {
        Map<String, String> headers = new HashMap<String, String>();
        if (etag != null) headers.put("etag", etag);
        return result(200, headers, body().toString());
    }

    private static HttpResult jsonOk(JSONObject json) {
        return result(200, Collections.<String, String>emptyMap(), json.toString());
    }

    private static HttpResult notModified() {
        return result(304, Collections.<String, String>emptyMap(), "");
    }

    /** Scriptable transport, like the Dart {@code FakeServer}. */
    static final class FakeTransport implements HttpTransport {
        /** Answers a request; {@code index} is the call number, from 0. */
        interface Responder {
            HttpResult respond(HttpRequest request, int index) throws Exception;
        }

        final Responder responder;
        final List<HttpRequest> requests = new ArrayList<HttpRequest>();

        FakeTransport(Responder responder) {
            this.responder = responder;
        }

        @Override
        public HttpResult send(HttpRequest request) throws IOException {
            requests.add(request);
            try {
                return responder.respond(request, requests.size() - 1);
            } catch (IOException e) {
                throw e;
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException(e);
            }
        }
    }

    /** A store whose every call fails. */
    static final class ThrowingStore implements StateStore {
        @Override
        public JSONObject load() {
            throw new IllegalStateException("disk gone");
        }

        @Override
        public void save(JSONObject state) {
            throw new IllegalStateException("disk gone");
        }
    }

    private static ConfigClient clientFor(FakeTransport server, StateStore store, DeepLinkAllowlist override) {
        return new ConfigClient("https://example.test", PUBLISHABLE_KEY, "inst-1", store, override,
                server, new AfLog(false));
    }

    @Test
    void ok200ParsesDeepLinksAndAppAndCachesBodyAndEtag() throws Exception {
        MemoryStateStore store = new MemoryStateStore();
        FakeTransport server = new FakeTransport((r, i) -> ok("\"v1\""));
        ConfigClient client = clientFor(server, store, null);

        RemoteConfig config = client.fetch();

        assertNotNull(config);
        assertEquals(Arrays.asList("hidetheword.app"), client.deepLinks().domains);
        assertEquals(Arrays.asList("htw"), client.deepLinks().schemes);
        assertEquals("app_htw", client.app().id);
        assertEquals("app.hidetheword.android", client.app().androidPackage);

        assertEquals(1, server.requests.size());
        HttpRequest req = server.requests.get(0);
        assertEquals("https://example.test/api/sdk/v1/config", req.url);
        assertEquals("GET", req.method);
        assertEquals("Bearer " + PUBLISHABLE_KEY, req.headers.get("Authorization"));
        assertEquals("inst-1", req.headers.get("X-AF-Installation"));
        assertFalse(req.headers.containsKey("If-None-Match"));

        JSONObject cached = store.load().getJSONObject(ConfigClient.STATE_KEY);
        assertEquals("\"v1\"", cached.getString("etag"));
        assertEquals(canon(body()), canon(cached.getJSONObject("body")));
    }

    @Test
    void secondFetchSendsIfNoneMatchAndServesTheCacheOn304() throws Exception {
        MemoryStateStore store = new MemoryStateStore();
        FakeTransport server = new FakeTransport((r, i) -> i == 0 ? ok("\"v1\"") : notModified());
        ConfigClient client = clientFor(server, store, null);

        client.fetch();
        RemoteConfig config = client.fetch();

        assertEquals("\"v1\"", server.requests.get(1).headers.get("If-None-Match"));
        assertEquals(Arrays.asList("hidetheword.app"), config.deepLinks.domains);
        assertEquals("Hide the Word", client.app().name);
        // The 304 does not rewrite the cache.
        JSONObject cached = store.load().getJSONObject(ConfigClient.STATE_KEY);
        assertEquals("\"v1\"", cached.getString("etag"));
    }

    @Test
    void aNewClientOnTheSameStoreServesTheCacheOffline() throws Exception {
        MemoryStateStore store = new MemoryStateStore();
        clientFor(new FakeTransport((r, i) -> ok("\"v1\"")), store, null).fetch();

        FakeTransport offline = new FakeTransport((r, i) -> {
            throw new IOException("no network");
        });
        ConfigClient client = clientFor(offline, store, null);
        assertNull(client.deepLinks(), "nothing served before a fetch");

        RemoteConfig config = client.fetch();

        assertEquals(Arrays.asList("htw"), config.deepLinks.schemes);
        assertEquals(Arrays.asList("hidetheword.app"), client.deepLinks().domains);
        assertEquals("\"v1\"", offline.requests.get(0).headers.get("If-None-Match"));
    }

    @Test
    void networkErrorWithNoCacheReturnsNullAndExposesNothing() {
        ConfigClient client = clientFor(
                new FakeTransport((r, i) -> {
                    throw new IOException("no network");
                }),
                new MemoryStateStore(), null);

        assertNull(client.fetch());
        assertNull(client.deepLinks());
        assertNull(client.app());
    }

    @Test
    void status500AndAMalformedBodyBothFallBackToTheCache() throws Exception {
        MemoryStateStore store = new MemoryStateStore();
        clientFor(new FakeTransport((r, i) -> ok("\"v1\"")), store, null).fetch();

        FakeTransport bad = new FakeTransport((r, i) -> i == 0
                ? result(500, Collections.<String, String>emptyMap(), "oops")
                : result(200, Collections.<String, String>emptyMap(), "not json"));
        ConfigClient client = clientFor(bad, store, null);

        assertEquals(Arrays.asList("hidetheword.app"), client.fetch().deepLinks.domains);
        assertEquals(Arrays.asList("hidetheword.app"), client.fetch().deepLinks.domains);
        assertEquals(2, bad.requests.size());
    }

    @Test
    void ok200WithoutAnEtagIsCachedAndTheNextFetchIsUnconditional() throws Exception {
        MemoryStateStore store = new MemoryStateStore();
        FakeTransport server = new FakeTransport((r, i) -> ok(null));
        ConfigClient client = clientFor(server, store, null);

        client.fetch();
        client.fetch();

        assertFalse(server.requests.get(1).headers.containsKey("If-None-Match"));
        JSONObject cached = store.load().getJSONObject(ConfigClient.STATE_KEY);
        assertTrue(cached.isNull("etag"));
        assertEquals(canon(body()), canon(cached.getJSONObject("body")));
    }

    @Test
    void anAbsentDeepLinksBlockMeansNothingIsAllowed() throws Exception {
        JSONObject minimal = new JSONObject();
        minimal.put("configVersion", "m1-1");
        FakeTransport server = new FakeTransport((r, i) -> jsonOk(minimal));
        ConfigClient client = clientFor(server, new MemoryStateStore(), null);

        client.fetch();

        assertTrue(client.deepLinks().domains.isEmpty());
        assertTrue(client.deepLinks().schemes.isEmpty());
        assertNull(client.app());
    }

    @Test
    void aNew200ReplacesTheCachedAllowlist() throws Exception {
        MemoryStateStore store = new MemoryStateStore();
        FakeTransport server = new FakeTransport((r, i) -> {
            int version = i + 1;
            JSONObject deepLinks = new JSONObject();
            deepLinks.put("domains", new org.json.JSONArray(Arrays.asList("v" + version + ".example")));
            deepLinks.put("schemes", new org.json.JSONArray());
            JSONObject b = new JSONObject();
            b.put("deepLinks", deepLinks);
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("etag", "\"v" + version + "\"");
            return result(200, headers, b.toString());
        });
        ConfigClient client = clientFor(server, store, null);

        client.fetch();
        client.fetch();

        assertEquals(Arrays.asList("v2.example"), client.deepLinks().domains);
        assertEquals("\"v1\"", server.requests.get(1).headers.get("If-None-Match"));
    }

    @Test
    void deepLinkAllowlistOverridesTheCachedAllowlist() throws Exception {
        MemoryStateStore store = new MemoryStateStore();
        clientFor(new FakeTransport((r, i) -> ok("\"v1\"")), store, null).fetch();

        DeepLinkAllowlist override = new DeepLinkAllowlist(Arrays.asList("host.example"), null);
        ConfigClient client = clientFor(
                new FakeTransport((r, i) -> {
                    throw new IOException("offline");
                }),
                store, override);

        assertSame(override, client.deepLinks(), "before any fetch");
        client.fetch();
        assertEquals(Arrays.asList("host.example"), client.deepLinks().domains);
        assertTrue(client.deepLinks().schemes.isEmpty(), "replaced as a whole");
        assertEquals("app_htw", client.app().id, "app still comes from config");
    }

    @Test
    void aFailingStoreDoesNotStopAFreshConfigFromBeingServed() throws Exception {
        FakeTransport server = new FakeTransport((r, i) -> ok("\"v1\""));
        ConfigClient client = new ConfigClient("https://example.test", PUBLISHABLE_KEY, "inst-1",
                new ThrowingStore(), null, server, new AfLog(false));

        RemoteConfig config = client.fetch();

        assertEquals(Arrays.asList("hidetheword.app"), config.deepLinks.domains);
        assertEquals(Arrays.asList("htw"), client.deepLinks().schemes);
    }

    @Test
    void loadCachedServesTheCacheWithoutARequest() throws Exception {
        MemoryStateStore store = new MemoryStateStore();
        clientFor(new FakeTransport((r, i) -> ok("\"v1\"")), store, null).fetch();

        FakeTransport server = new FakeTransport((r, i) -> {
            throw new IllegalStateException("must not be called");
        });
        ConfigClient client = clientFor(server, store, null);

        RemoteConfig config = client.loadCached();

        assertEquals("Hide the Word", config.app.name);
        assertEquals(Arrays.asList("hidetheword.app"), client.deepLinks().domains);
        assertTrue(server.requests.isEmpty());
    }
}
