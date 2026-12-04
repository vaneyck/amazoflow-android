package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class OptionsTest {

    @Test
    void defaultsMatchDart() {
        AmazoflowOptions o = new AmazoflowOptions.Builder().build();
        assertEquals("https://amazoflow.com", o.host);
        assertEquals(30000L, o.flushIntervalMs);
        assertEquals(50, o.batchSize);
        assertEquals(10000, o.maxQueue);
        assertTrue(o.autocaptureLifecycle);
        assertTrue(o.autocaptureScreens);
        assertFalse(o.debugLogging);
        assertTrue(o.enabled);
        assertNull(o.deepLinkAllowlist);
        assertEquals("android", o.sdkWrapper);
    }

    @Test
    void builderOverridesEveryField() {
        DeepLinkAllowlist allow = new DeepLinkAllowlist(Arrays.asList("example.com"), Arrays.asList("myapp"));
        AmazoflowOptions o = new AmazoflowOptions.Builder()
                .host("http://localhost:8080")
                .flushIntervalMs(5000L)
                .batchSize(10)
                .maxQueue(20)
                .autocaptureLifecycle(false)
                .autocaptureScreens(false)
                .debugLogging(true)
                .enabled(false)
                .deepLinkAllowlist(allow)
                .sdkWrapper("flutter")
                .build();
        assertEquals("http://localhost:8080", o.host);
        assertEquals(5000L, o.flushIntervalMs);
        assertEquals(10, o.batchSize);
        assertEquals(20, o.maxQueue);
        assertFalse(o.autocaptureLifecycle);
        assertFalse(o.autocaptureScreens);
        assertTrue(o.debugLogging);
        assertFalse(o.enabled);
        assertEquals(allow, o.deepLinkAllowlist);
        assertEquals("flutter", o.sdkWrapper);
    }

    @Test
    void builderDefaultsAreNotSharedBetweenBuilds() {
        AmazoflowOptions a = new AmazoflowOptions.Builder().batchSize(7).build();
        AmazoflowOptions b = new AmazoflowOptions.Builder().build();
        assertEquals(7, a.batchSize);
        assertEquals(50, b.batchSize);
    }

    @Test
    void deepLinkAllowlistKeepsValues() {
        DeepLinkAllowlist d = new DeepLinkAllowlist(Arrays.asList("a.com", "b.com"), Arrays.asList("myapp"));
        assertEquals(Arrays.asList("a.com", "b.com"), d.domains);
        assertEquals(Arrays.asList("myapp"), d.schemes);
    }

    @Test
    void deepLinkAllowlistNullListsBecomeEmpty() {
        DeepLinkAllowlist d = new DeepLinkAllowlist(null, null);
        assertTrue(d.domains.isEmpty());
        assertTrue(d.schemes.isEmpty());
    }

    @Test
    void deepLinkAllowlistListsAreUnmodifiableAndCopied() {
        List<String> source = new ArrayList<String>();
        source.add("a.com");
        DeepLinkAllowlist d = new DeepLinkAllowlist(source, null);
        source.add("late.com");
        assertEquals(1, d.domains.size());
        assertThrows(UnsupportedOperationException.class, () -> d.domains.add("x.com"));
        assertThrows(UnsupportedOperationException.class, () -> d.schemes.add("x"));
    }
}
