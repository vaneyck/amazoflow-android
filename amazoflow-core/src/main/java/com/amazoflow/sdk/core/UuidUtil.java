package com.amazoflow.sdk.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * UUID generation (RFC 4122 v4 and v5) and receipt message ids. Port of the Dart {@code uuid.dart}.
 * Output is lower-case and hyphenated.
 */
public final class UuidUtil {

    /** Namespace for receipt message ids: uuidv5(NAMESPACE_URL, {@code https://amazoflow.com/spec/sdk/receipt}). */
    public static final String RECEIPT_NAMESPACE = "9d742aaf-a838-5112-a725-b1304ef88bc9";

    private static final SecureRandom SECURE = new SecureRandom();
    private static final Pattern HEX32 = Pattern.compile("[0-9a-fA-F]{32}");
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private UuidUtil() {
    }

    /**
     * Generates a random RFC 4122 version 4 UUID.
     *
     * @return the UUID as a lower-case hyphenated string
     */
    public static String v4() {
        byte[] b = new byte[16];
        SECURE.nextBytes(b);
        b[6] = (byte) ((b[6] & 0x0f) | 0x40);
        b[8] = (byte) ((b[8] & 0x3f) | 0x80);
        return formatUuid(b);
    }

    /**
     * Generates a name-based RFC 4122 version 5 (SHA-1) UUID.
     *
     * @param namespace a UUID string (hyphens optional)
     * @param name      the name, hashed as UTF-8
     * @return the UUID as a lower-case hyphenated string
     * @throws IllegalArgumentException if {@code namespace} is not a UUID or {@code name} is null
     */
    public static String v5(String namespace, String name) {
        byte[] ns = parseUuid(namespace);
        if (name == null) {
            throw new IllegalArgumentException("name is null");
        }
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        MessageDigest md = sha1();
        md.update(ns);
        md.update(nameBytes);
        byte[] b = Arrays.copyOf(md.digest(), 16);
        b[6] = (byte) ((b[6] & 0x0f) | 0x50);
        b[8] = (byte) ((b[8] & 0x3f) | 0x80);
        return formatUuid(b);
    }

    /**
     * The stable {@code messageId} of a receipt: uuidv5 of {@code nid|installationId|type|actionId}, with an
     * empty action id when {@code actionIdOrNull} is null.
     *
     * @param nid            notification id
     * @param installationId installation id
     * @param type           receipt type
     * @param actionIdOrNull action id, or null when absent
     * @return the message id
     * @throws IllegalArgumentException if any part is null or contains {@code |}
     */
    public static String receiptMessageId(String nid, String installationId, String type, String actionIdOrNull) {
        String action = actionIdOrNull == null ? "" : actionIdOrNull;
        requirePart("nid", nid);
        requirePart("installationId", installationId);
        requirePart("type", type);
        requirePart("actionId", action);
        return v5(RECEIPT_NAMESPACE, nid + "|" + installationId + "|" + type + "|" + action);
    }

    private static void requirePart(String label, String part) {
        if (part == null) {
            throw new IllegalArgumentException(label + " is null");
        }
        if (part.indexOf('|') >= 0) {
            throw new IllegalArgumentException(label + " must not contain \"|\"");
        }
    }

    private static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is not available", e);
        }
    }

    private static String formatUuid(byte[] b) {
        StringBuilder sb = new StringBuilder(36);
        for (int i = 0; i < 16; i++) {
            if (i == 4 || i == 6 || i == 8 || i == 10) {
                sb.append('-');
            }
            sb.append(HEX[(b[i] >> 4) & 0x0f]).append(HEX[b[i] & 0x0f]);
        }
        return sb.toString();
    }

    private static byte[] parseUuid(String uuid) {
        if (uuid == null) {
            throw new IllegalArgumentException("namespace is null");
        }
        String hex = uuid.replace("-", "");
        if (!HEX32.matcher(hex).matches()) {
            throw new IllegalArgumentException("namespace is not a UUID: " + uuid);
        }
        byte[] out = new byte[16];
        for (int i = 0; i < 16; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
