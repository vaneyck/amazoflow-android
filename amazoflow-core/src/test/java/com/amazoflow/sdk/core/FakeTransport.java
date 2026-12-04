package com.amazoflow.sdk.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Port of the Dart {@code FakeServer} (test/support/fakes.dart): records every request and answers with a
 * scriptable {@link Responder}. By default every batch item is {@code ok} and {@code /devices} answers 201.
 */
final class FakeTransport implements HttpTransport {

    /** Chooses the answer for a request. May throw {@link IOException} to simulate a network failure. */
    interface Responder {
        HttpResult respond(Recorded r, int callIndex) throws IOException;
    }

    /** Decoded view of a request the fake received. */
    static final class Recorded {
        final String method;
        final String url;
        final Map<String, String> headers;
        private final byte[] body;

        Recorded(HttpRequest r) {
            this.method = r.method;
            this.url = r.url;
            this.headers = Collections.unmodifiableMap(new HashMap<String, String>(r.headers));
            this.body = r.body == null ? new byte[0] : r.body.clone();
        }

        /** The path, for example {@code /api/sdk/v1/batch}. */
        String path() {
            int start = url.indexOf('/', url.indexOf("//") + 2);
            return start < 0 ? "/" : url.substring(start);
        }

        /** The request body decoded (gunzipped when {@code Content-Encoding: gzip}) and parsed. */
        JSONObject json() throws IOException {
            byte[] raw = "gzip".equals(headers.get("Content-Encoding")) ? gunzip(body) : body;
            return new JSONObject(new String(raw, StandardCharsets.UTF_8));
        }

        /** The {@code items} of a batch body. */
        List<JSONObject> items() throws IOException {
            JSONArray arr = json().getJSONArray("items");
            List<JSONObject> out = new ArrayList<JSONObject>();
            for (int k = 0; k < arr.length(); k++) {
                out.add(arr.getJSONObject(k));
            }
            return out;
        }

        /** The raw bytes as sent (compressed when gzipped). */
        byte[] rawBody() {
            return body.clone();
        }
    }

    private final List<Recorded> requests = new ArrayList<Recorded>();
    private Responder responder;

    FakeTransport() {
        this(null);
    }

    FakeTransport(Responder responder) {
        this.responder = responder != null ? responder : new Responder() {
            @Override
            public HttpResult respond(Recorded r, int callIndex) {
                return defaultResponder(r, callIndex);
            }
        };
    }

    void setResponder(Responder responder) {
        this.responder = responder;
    }

    @Override
    public HttpResult send(HttpRequest request) throws IOException {
        Recorded rec;
        int index;
        synchronized (requests) {
            rec = new Recorded(request);
            requests.add(rec);
            index = requests.size() - 1;
        }
        return responder.respond(rec, index);
    }

    /** Every request received, in order. */
    List<Recorded> requests() {
        synchronized (requests) {
            return new ArrayList<Recorded>(requests);
        }
    }

    /** Requests to {@code /batch}. */
    List<Recorded> batches() {
        List<Recorded> out = new ArrayList<Recorded>();
        for (Recorded r : requests()) {
            if (r.path().endsWith("/batch")) {
                out.add(r);
            }
        }
        return out;
    }

    /** Requests to {@code /devices}. */
    List<Recorded> devices() {
        List<Recorded> out = new ArrayList<Recorded>();
        for (Recorded r : requests()) {
            if (r.path().endsWith("/devices")) {
                out.add(r);
            }
        }
        return out;
    }

    /** Default answer: 201 for {@code /devices}, and {@code ok} for every item of a batch. */
    static HttpResult defaultResponder(Recorded r, int callIndex) {
        if (r.path().endsWith("/devices")) {
            return jsonResponse("{\"installationId\":\"x\",\"versions\":{\"config\":\"m1-1\"}}", 201,
                    noHeaders());
        }
        int n;
        try {
            n = r.items().size();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        JSONArray results = new JSONArray();
        for (int k = 0; k < n; k++) {
            JSONObject item = new JSONObject();
            item.put("i", k);
            item.put("status", "ok");
            results.put(item);
        }
        JSONObject body = new JSONObject();
        body.put("results", results);
        body.put("versions", new JSONObject().put("config", "m1-1"));
        return jsonResponse(body.toString(), 200, noHeaders());
    }

    /** A JSON response with lower-case header names. */
    static HttpResult jsonResponse(String body, int status, Map<String, String> headers) {
        Map<String, String> h = new HashMap<String, String>();
        h.put("content-type", "application/json");
        h.putAll(headers);
        return new HttpResult(status, h, body.getBytes(StandardCharsets.UTF_8));
    }

    /** A JSON response from a JSON object. */
    static HttpResult jsonResponse(JSONObject body, int status, Map<String, String> headers) {
        return jsonResponse(body.toString(), status, headers);
    }

    /** A plain-text response. */
    static HttpResult textResponse(String body, int status) {
        return new HttpResult(status, noHeaders(), body.getBytes(StandardCharsets.UTF_8));
    }

    /** An empty header map. */
    static Map<String, String> noHeaders() {
        return new HashMap<String, String>();
    }

    /** A one-entry header map. */
    static Map<String, String> header(String name, String value) {
        Map<String, String> h = new HashMap<String, String>();
        h.put(name, value);
        return h;
    }

    static byte[] gunzip(byte[] raw) throws IOException {
        InputStream in = new GZIPInputStream(new ByteArrayInputStream(raw));
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }
}
