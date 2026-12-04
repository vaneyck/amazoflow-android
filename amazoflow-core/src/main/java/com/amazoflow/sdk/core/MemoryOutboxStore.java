package com.amazoflow.sdk.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.GregorianCalendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONObject;

/**
 * In-memory {@link OutboxStore}, the behaviour reference for {@link FileOutboxStore} (Dart
 * {@code MemoryOutboxStore}).
 *
 * <p>FIFO order. {@link #add} evicts down to {@code maxQueue}, removing the oldest item whose
 * {@code kind} is not {@code identify} first, and the oldest overall only when nothing else is
 * left. {@link #peek} first drops items whose {@code ts} is older than {@code maxAgeMs} relative
 * to the clock. Items with a missing or unparseable {@code ts} are kept. All public methods are
 * synchronized, so order holds under concurrent use.
 */
public class MemoryOutboxStore implements OutboxStore {
    /** Default queue limit (Dart {@code defaultMaxQueue}). */
    public static final int DEFAULT_MAX_QUEUE = 10000;

    /** Default maximum item age: seven days in milliseconds (Dart {@code defaultMaxAge}). */
    public static final long DEFAULT_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L;

    private static final Pattern ISO_UTC = Pattern.compile(
            "^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d+))?(Z|[+-]\\d{2}:?\\d{2})?$");

    protected final int maxQueue;
    protected final long maxAgeMs;
    protected final Clock clock;

    /** The queued items, oldest first. Guarded by this store's monitor. */
    protected final List<JSONObject> items = new ArrayList<JSONObject>();

    /** Creates a store with the default limits and the system clock. */
    public MemoryOutboxStore() {
        this(DEFAULT_MAX_QUEUE, DEFAULT_MAX_AGE_MS, Clock.SYSTEM);
    }

    /**
     * @param maxQueue maximum number of items kept
     * @param maxAgeMs items older than this (ms, relative to {@code clock}) are dropped
     * @param clock source of the current time
     */
    public MemoryOutboxStore(int maxQueue, long maxAgeMs, Clock clock) {
        this.maxQueue = maxQueue;
        this.maxAgeMs = maxAgeMs;
        this.clock = clock;
    }

    /** Hook: loads persisted items before the first operation. No-op in memory. */
    protected void ensureLoaded() {
    }

    /** Hook: called after {@link #items} gained exactly {@code added}. No-op in memory. */
    protected void persistAppend(JSONObject added) {
    }

    /** Hook: called after {@link #items} changed in any other way. No-op in memory. */
    protected void persistRewrite() {
    }

    @Override
    public synchronized void add(JSONObject item) {
        ensureLoaded();
        if (item == null) return;
        items.add(item);
        if (evict()) {
            persistRewrite();
        } else {
            persistAppend(item);
        }
    }

    @Override
    public synchronized List<JSONObject> peek(int limit) {
        ensureLoaded();
        if (expire()) persistRewrite();
        List<JSONObject> out = new ArrayList<JSONObject>();
        int n = Math.min(Math.max(limit, 0), items.size());
        for (int i = 0; i < n; i++) out.add(items.get(i));
        return out;
    }

    @Override
    public synchronized void remove(Collection<String> messageIds) {
        ensureLoaded();
        if (messageIds == null || messageIds.isEmpty()) return;
        Set<String> ids = new HashSet<String>(messageIds);
        int before = items.size();
        for (int i = items.size() - 1; i >= 0; i--) {
            if (ids.contains(items.get(i).opt("messageId"))) items.remove(i);
        }
        if (items.size() != before) persistRewrite();
    }

    @Override
    public synchronized int count() {
        ensureLoaded();
        return items.size();
    }

    /**
     * Evicts down to {@code maxQueue}: oldest non-identify first, then oldest overall.
     *
     * @return true when something was evicted
     */
    protected boolean evict() {
        boolean evicted = false;
        while (items.size() > maxQueue) {
            int idx = -1;
            for (int i = 0; i < items.size(); i++) {
                if (!"identify".equals(items.get(i).opt("kind"))) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) idx = 0;
            items.remove(idx);
            evicted = true;
        }
        return evicted;
    }

    /**
     * Drops items whose {@code ts} is strictly older than {@code clock - maxAgeMs}.
     *
     * @return true when something was dropped
     */
    protected boolean expire() {
        long cutoff = clock.nowMillis() - maxAgeMs;
        int before = items.size();
        for (int i = items.size() - 1; i >= 0; i--) {
            Object ts = items.get(i).opt("ts");
            Long millis = ts instanceof String ? IsoTime.parseLenient((String) ts) : null;
            if (millis != null && millis < cutoff) items.remove(i);
        }
        return items.size() != before;
    }

}
