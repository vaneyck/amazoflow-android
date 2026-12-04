package com.amazoflow.sdk.core;

import java.util.Map;

/** A response from an {@link HttpTransport}. Header names are lower-case. */
public final class HttpResult {
    public final int status;
    public final Map<String, String> headers;
    public final byte[] body;

    public HttpResult(int status, Map<String, String> headers, byte[] body) {
        this.status = status;
        this.headers = headers;
        this.body = body;
    }
}
