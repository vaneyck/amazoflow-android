package com.amazoflow.sdk.core;

import java.util.List;

import org.json.JSONObject;

/**
 * The two calls the sync engine and the profile tracker make. Blocking; called on the sync
 * thread. Never throws.
 */
public interface SyncApi {
    /** POST /devices with {@code {"profile": profile}}. */
    SendResult registerDevice(JSONObject profile);

    /** POST /batch. */
    SendResult sendBatch(List<JSONObject> items);
}
