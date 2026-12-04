package com.amazoflow.sdk.core;

import java.io.IOException;

/**
 * Blocking HTTP. Called on the sync thread only. Throws on network failure or timeout; any
 * HTTP status (including 4xx and 5xx) is returned, not thrown.
 */
public interface HttpTransport {
    HttpResult send(HttpRequest request) throws IOException;
}
