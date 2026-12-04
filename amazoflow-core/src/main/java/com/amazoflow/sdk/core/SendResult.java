package com.amazoflow.sdk.core;

import java.util.Collections;
import java.util.List;

import org.json.JSONObject;

/** Result of one HTTP call to the SDK API. */
public final class SendResult {
    public final SendStatus status;
    /** Null when there was no HTTP response. */
    public final Integer httpStatus;
    public final List<ItemResult> results;
    /** Milliseconds, from the {@code Retry-After} header; null when absent. */
    public final Long retryAfterMs;
    /** The decoded JSON body, or null. */
    public final JSONObject body;

    public SendResult(SendStatus status, Integer httpStatus, List<ItemResult> results,
                      Long retryAfterMs, JSONObject body) {
        this.status = status;
        this.httpStatus = httpStatus;
        this.results = results == null ? Collections.<ItemResult>emptyList() : results;
        this.retryAfterMs = retryAfterMs;
        this.body = body;
    }

    public static SendResult of(SendStatus status) {
        return new SendResult(status, null, null, null, null);
    }
}
