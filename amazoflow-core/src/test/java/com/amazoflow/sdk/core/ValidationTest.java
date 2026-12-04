package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class ValidationTest {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static String rep(char c, int n) {
        char[] chars = new char[n];
        java.util.Arrays.fill(chars, c);
        return new String(chars);
    }

    /** Wraps {@code inner} in {@code levels} single-element lists. */
    private static Object nested(Object inner, int levels) {
        Object v = inner;
        for (int i = 0; i < levels; i++) {
            List<Object> l = new ArrayList<Object>();
            l.add(v);
            v = l;
        }
        return v;
    }

    private static Map<String, Object> manyProps(int n) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < n; i++) {
            m.put("k" + i, i);
        }
        return m;
    }

    // ---- eventName ----

    @Test
    void eventNameAcceptsValidName() {
        assertNull(Validation.eventName("CompleteLesson"));
    }

    @Test
    void eventNameRejectsEmpty() {
        assertEquals("event name is empty", Validation.eventName(""));
    }

    @Test
    void eventNameLengthLimitIs64() {
        assertNull(Validation.eventName(rep('a', 64)));
        assertEquals("event name longer than 64 characters", Validation.eventName(rep('a', 65)));
    }

    // ---- properties ----

    @Test
    void propertiesNullIsValid() {
        assertNull(Validation.properties(null));
    }

    @Test
    void propertiesCountLimitIs50() {
        assertNull(Validation.properties(manyProps(50)));
        assertEquals("more than 50 properties", Validation.properties(manyProps(51)));
    }

    @Test
    void propertiesRejectNaNAndInfinity() {
        assertEquals("property \"a\" is not JSON-compatible",
                Validation.properties(map("a", Double.NaN)));
        assertEquals("property \"a\" is not JSON-compatible",
                Validation.properties(map("a", Double.POSITIVE_INFINITY)));
        assertEquals("property \"a\" is not JSON-compatible",
                Validation.properties(map("a", Float.NEGATIVE_INFINITY)));
    }

    @Test
    void propertiesAcceptScalarsAndNull() {
        assertNull(Validation.properties(map("s", "x", "b", true, "i", 3, "d", 2.5, "n", null)));
    }

    @Test
    void propertiesRejectUnsupportedTypes() {
        assertEquals("property \"o\" is not JSON-compatible",
                Validation.properties(map("o", new Object())));
        assertEquals("property \"c\" is not JSON-compatible",
                Validation.properties(map("c", Character.valueOf('x'))));
    }

    @Test
    void propertiesRejectNonStringKeyInNestedMap() {
        Map<Object, Object> inner = new LinkedHashMap<Object, Object>();
        inner.put(Integer.valueOf(1), "x");
        assertEquals("property \"m\" is not JSON-compatible",
                Validation.properties(map("m", inner)));
    }

    @Test
    void propertiesAcceptNestedMapListAndOrgJsonValues() {
        Map<String, Object> inner = map("k", "v");
        assertNull(Validation.properties(map("m", inner, "l", nested("x", 3))));
        assertNull(Validation.properties(map("jo", new JSONObject("{\"a\":[1,2,{\"b\":null}]}"))));
        assertNull(Validation.properties(map("ja", new JSONArray("[1,\"two\",null]"))));
        assertNull(Validation.properties(map("nullish", JSONObject.NULL)));
    }

    @Test
    void propertiesDepthLimitIsEight() {
        // Scalar at depth n (n lists around it) is valid for n <= 8.
        assertNull(Validation.properties(map("a", nested("x", 8))));
        assertEquals("property \"a\" is not JSON-compatible",
                Validation.properties(map("a", nested("x", 9))));
    }

    // ---- userProperties ----

    @Test
    void userPropertiesRejectEmptyAndNull() {
        assertEquals("no properties", Validation.userProperties(new LinkedHashMap<String, Object>()));
        assertEquals("no properties", Validation.userProperties(null));
    }

    @Test
    void userPropertiesCountLimitIs50() {
        assertNull(Validation.userProperties(manyProps(50)));
        assertEquals("more than 50 properties", Validation.userProperties(manyProps(51)));
    }

    @Test
    void userPropertiesAcceptScalarsOnly() {
        assertNull(Validation.userProperties(map("s", "x", "b", false, "i", 7, "d", 1.5, "n", null)));
    }

    @Test
    void userPropertiesRejectNonScalars() {
        assertEquals("user property \"l\" is not a JSON scalar",
                Validation.userProperties(map("l", nested("x", 1))));
        assertEquals("user property \"m\" is not a JSON scalar",
                Validation.userProperties(map("m", map("k", "v"))));
    }

    @Test
    void userPropertiesRejectNaN() {
        assertEquals("user property \"d\" is not a JSON scalar",
                Validation.userProperties(map("d", Double.NaN)));
    }

    // ---- userId ----

    @Test
    void userIdRules() {
        assertEquals("userId is empty", Validation.userId(""));
        assertEquals("userId is empty", Validation.userId(null));
        assertNull(Validation.userId("user_123"));
        assertNull(Validation.userId(rep('u', 256)));
        assertEquals("userId longer than 256 characters", Validation.userId(rep('u', 257)));
        assertEquals("userId contains \"/\"", Validation.userId("a/b"));
    }

    // ---- filterTraits ----

    @Test
    void filterTraitsNullStaysNull() {
        assertNull(Validation.filterTraits(null));
    }

    @Test
    void filterTraitsDropsEverythingWhenNothingSurvives() {
        assertNull(Validation.filterTraits(new LinkedHashMap<String, Object>()));
        assertNull(Validation.filterTraits(map("email", "", "name", 1, "photoUrl", null, "other", "x")));
    }

    @Test
    void filterTraitsKeepsOnlyNonEmptyStringsForKnownKeys() {
        Map<String, Object> out = Validation.filterTraits(
                map("email", "a@b.c", "name", "Nina", "other", "x", "photoUrl", "https://x.y/p.png"));
        assertEquals(3, out.size());
        assertEquals("a@b.c", out.get("email"));
        assertEquals("Nina", out.get("name"));
        assertEquals("https://x.y/p.png", out.get("photoUrl"));
        assertNull(out.get("other"));
    }

    @Test
    void filterTraitsKeepsSingleValidKey() {
        Map<String, Object> out = Validation.filterTraits(map("name", "Nina", "email", 5));
        assertEquals(1, out.size());
        assertEquals("Nina", out.get("name"));
    }
}
