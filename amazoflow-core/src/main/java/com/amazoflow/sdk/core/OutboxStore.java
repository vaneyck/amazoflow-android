package com.amazoflow.sdk.core;

import java.util.Collection;
import java.util.List;

import org.json.JSONObject;

/**
 * Durable FIFO queue of wire items (JSON objects with at least {@code messageId}, {@code kind}
 * and {@code ts}). Thread-safe.
 */
public interface OutboxStore {
    /** Appends the item, evicting old items if the queue exceeds its limit. */
    void add(JSONObject item);

    /** Returns up to {@code limit} of the oldest items, after dropping expired ones. */
    List<JSONObject> peek(int limit);

    /** Removes the items with the given message ids. */
    void remove(Collection<String> messageIds);

    int count();
}
