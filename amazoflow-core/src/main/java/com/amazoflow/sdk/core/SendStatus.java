package com.amazoflow.sdk.core;

/** Outcome class of one HTTP call to the SDK API. */
public enum SendStatus {
    /** 2xx; for batches see {@link SendResult#results}. */
    OK,
    /** Network error, 5xx, 429 or any other transient failure. */
    RETRY,
    /** 401: bad or revoked key. The SDK pauses. */
    UNAUTHORIZED,
    /** 413: body too large. Send fewer items. */
    TOO_LARGE,
    /** 400: invalid body. Split the batch to find the culprit. */
    BAD_REQUEST
}
