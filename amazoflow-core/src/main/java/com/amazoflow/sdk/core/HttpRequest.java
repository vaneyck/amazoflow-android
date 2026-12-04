package com.amazoflow.sdk.core;

import java.util.Map;

/** A request handed to an {@link HttpTransport}. */
public final class HttpRequest {
    public final String method;
    public final String url;
    public final Map<String, String> headers;
    /** May be null (GET). */
    public final byte[] body;
    public final int timeoutMs;

    public HttpRequest(String method, String url, Map<String, String> headers, byte[] body, int timeoutMs) {
        this.method = method;
        this.url = url;
        this.headers = headers;
        this.body = body;
        this.timeoutMs = timeoutMs;
    }
}
