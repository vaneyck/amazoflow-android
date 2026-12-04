package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** Port of test/uuid5_test.dart, plus v4 checks. */
class UuidUtilTest {

    private static final String NAMESPACE_URL = "6ba7b811-9dad-11d1-80b4-00c04fd430c8";
    private static final Pattern V4 =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    private static JSONObject fixture() throws Exception {
        try (InputStream in = UuidUtilTest.class.getResourceAsStream("/fixtures/receipts/uuidv5.json")) {
            assertNotNull(in, "fixture receipts/uuidv5.json is missing from test resources");
            return new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static String rep(char c, int n) {
        char[] chars = new char[n];
        java.util.Arrays.fill(chars, c);
        return new String(chars);
    }

    @Test
    void everyFixtureVectorNameAndMessageId() throws Exception {
        JSONObject f = fixture();
        String namespace = f.getString("namespace");
        JSONArray vectors = f.getJSONArray("vectors");
        assertTrue(vectors.length() > 0);
        for (int i = 0; i < vectors.length(); i++) {
            JSONObject v = vectors.getJSONObject(i);
            String name = v.getString("name");
            assertEquals(v.getString("messageId"), UuidUtil.v5(namespace, name), name);
        }
    }

    @Test
    void everyFixtureVectorReceiptMessageIdFromParts() throws Exception {
        JSONArray vectors = fixture().getJSONArray("vectors");
        for (int i = 0; i < vectors.length(); i++) {
            JSONObject v = vectors.getJSONObject(i);
            String id = UuidUtil.receiptMessageId(
                    v.getString("nid"),
                    v.getString("installationId"),
                    v.getString("type"),
                    v.getString("actionId"));
            assertEquals(v.getString("messageId"), id, v.getString("name"));
        }
    }

    @Test
    void nameIsTheJoinedPartsWithEmptyActionIdWhenAbsent() throws Exception {
        JSONArray vectors = fixture().getJSONArray("vectors");
        for (int i = 0; i < vectors.length(); i++) {
            JSONObject v = vectors.getJSONObject(i);
            String joined = v.getString("nid") + "|" + v.getString("installationId") + "|"
                    + v.getString("type") + "|" + v.getString("actionId");
            assertEquals(v.getString("name"), joined);
        }
    }

    @Test
    void receiptMessageIdWithNoActionIdEqualsEmptyOne() {
        assertEquals(
                UuidUtil.receiptMessageId("n_x", "inst_1", "scheduled", ""),
                UuidUtil.receiptMessageId("n_x", "inst_1", "scheduled", null));
    }

    @Test
    void receiptNamespaceIsUuidV5OfReceiptUrl() throws Exception {
        assertEquals(
                UuidUtil.RECEIPT_NAMESPACE,
                UuidUtil.v5(NAMESPACE_URL, "https://amazoflow.com/spec/sdk/receipt"));
        assertEquals(fixture().getString("namespace"), UuidUtil.RECEIPT_NAMESPACE);
    }

    @Test
    void matchesRfc4122DnsExample() {
        assertEquals(
                "886313e1-3b8a-5372-9b90-0c9aee199e5d",
                UuidUtil.v5("6ba7b810-9dad-11d1-80b4-00c04fd430c8", "python.org"));
    }

    @Test
    void sha1PaddingBoundariesAndMultiBlockNames() {
        assertEquals("e9455ab9-6ce4-5ea7-a41e-40acb3c5ccea",
                UuidUtil.v5(UuidUtil.RECEIPT_NAMESPACE, rep('x', 55)));
        assertEquals("aa5b1654-68e7-5068-b9dc-04c32d809b08",
                UuidUtil.v5(UuidUtil.RECEIPT_NAMESPACE, rep('x', 56)));
        assertEquals("23cef947-a6f5-564d-9e67-142df26fa989",
                UuidUtil.v5(UuidUtil.RECEIPT_NAMESPACE, rep('y', 119)));
        assertEquals("1af02cd7-063a-5332-97e9-762acd8bd192",
                UuidUtil.v5(UuidUtil.RECEIPT_NAMESPACE, rep('y', 120)));
    }

    @Test
    void nonAsciiNamesAreHashedAsUtf8() {
        assertEquals(
                "8d03ae7a-8a8b-5742-89f0-ef150b9b08ac",
                UuidUtil.v5(UuidUtil.RECEIPT_NAMESPACE, "n_abc|inst_é|opened|default"));
    }

    @Test
    void v5VersionAndVariantBitsAreSet() {
        String id = UuidUtil.v5(UuidUtil.RECEIPT_NAMESPACE, "anything");
        assertEquals('5', id.charAt(14));
        assertTrue("89ab".indexOf(id.charAt(19)) >= 0);
    }

    @Test
    void v5RejectsNamespaceThatIsNotAUuid() {
        assertThrows(IllegalArgumentException.class, () -> UuidUtil.v5("not-a-uuid", "x"));
    }

    @Test
    void receiptMessageIdRejectsPartContainingPipe() {
        assertThrows(IllegalArgumentException.class,
                () -> UuidUtil.receiptMessageId("n_a|b", "inst_1", "opened", null));
        assertThrows(IllegalArgumentException.class,
                () -> UuidUtil.receiptMessageId("n_a", "inst_1", "opened", "x|y"));
    }

    @Test
    void v4HasFormatVersionAndVariant() {
        for (int i = 0; i < 200; i++) {
            String id = UuidUtil.v4();
            assertTrue(V4.matcher(id).matches(), id);
        }
    }

    @Test
    void v4ValuesAreDistinct() {
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < 1000; i++) {
            seen.add(UuidUtil.v4());
        }
        assertEquals(1000, seen.size());
    }
}
