package com.amazoflow.sdk.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * A notification the user opened, or tapped an action button on. Port of the Dart
 * {@code NotificationOpen}.
 *
 * <p>Equality compares {@code metadata} by content with keys in sorted order, so two
 * objects built from the same JSON compare equal regardless of key insertion order.
 */
public final class NotificationOpen {
    /** Notification id (`n_...`), as sent in the push payload. */
    public final String nid;
    /** {@code opened} (the notification body) or {@code action_tapped} (an action button). */
    public final String type;
    /** When the response was received, epoch milliseconds, UTC. */
    public final long atMillis;
    /** The action identifier for {@code action_tapped}; null otherwise. */
    public final String actionId;
    /** The link from the push, as received, not validated here; null when absent. */
    public final String deepLink;
    /** The opaque {@code m} object from the push, or null. */
    public final JSONObject metadata;

    /**
     * @param nid notification id
     * @param type {@code opened} or {@code action_tapped}
     * @param atMillis when the response was received, epoch milliseconds
     * @param actionId action identifier for {@code action_tapped}, else null
     * @param deepLink deep link as received, else null
     * @param metadata opaque metadata object, else null
     */
    public NotificationOpen(String nid, String type, long atMillis, String actionId,
                            String deepLink, JSONObject metadata) {
        this.nid = nid;
        this.type = type;
        this.atMillis = atMillis;
        this.actionId = actionId;
        this.deepLink = deepLink;
        this.metadata = metadata;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof NotificationOpen)) {
            return false;
        }
        NotificationOpen other = (NotificationOpen) o;
        return atMillis == other.atMillis
                && equal(nid, other.nid)
                && equal(type, other.type)
                && equal(actionId, other.actionId)
                && equal(deepLink, other.deepLink)
                && equal(canonical(metadata), canonical(other.metadata));
    }

    @Override
    public int hashCode() {
        int h = nid == null ? 0 : nid.hashCode();
        h = 31 * h + (type == null ? 0 : type.hashCode());
        h = 31 * h + (int) (atMillis ^ (atMillis >>> 32));
        h = 31 * h + (actionId == null ? 0 : actionId.hashCode());
        h = 31 * h + (deepLink == null ? 0 : deepLink.hashCode());
        h = 31 * h + (canonical(metadata) == null ? 0 : canonical(metadata).hashCode());
        return h;
    }

    @Override
    public String toString() {
        return "NotificationOpen(nid: " + nid + ", type: " + type + ", atMillis: " + atMillis
                + (actionId == null ? "" : ", actionId: " + actionId)
                + (deepLink == null ? "" : ", deepLink: " + deepLink)
                + (metadata == null ? "" : ", metadata: " + metadata)
                + ")";
    }

    private static boolean equal(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }

    /** Key-sorted JSON text of {@code o}, or null when {@code o} is null. */
    static String canonical(Object o) {
        if (o == null) {
            return null;
        }
        return canonicalValue(o);
    }

    private static String canonicalValue(Object value) {
        if (value instanceof JSONObject) {
            JSONObject obj = (JSONObject) value;
            List<String> keys = new ArrayList<String>();
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                keys.add(it.next());
            }
            Collections.sort(keys);
            StringBuilder sb = new StringBuilder("{");
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                String key = keys.get(i);
                sb.append(JSONObject.quote(key)).append(':')
                        .append(canonicalValue(obj.opt(key)));
            }
            return sb.append('}').toString();
        }
        if (value instanceof JSONArray) {
            JSONArray arr = (JSONArray) value;
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < arr.length(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(canonicalValue(arr.opt(i)));
            }
            return sb.append(']').toString();
        }
        if (value instanceof String) {
            return JSONObject.quote((String) value);
        }
        return String.valueOf(value);
    }
}
