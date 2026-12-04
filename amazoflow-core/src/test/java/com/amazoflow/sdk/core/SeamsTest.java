package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class SeamsTest {
    @Test
    void rawDeviceInfoEmptyHasNullFieldsAndNoLocales() {
        RawDeviceInfo raw = RawDeviceInfo.empty();
        assertNull(raw.appId);
        assertEquals(0, raw.locales.size());
    }

    @Test
    void orgJsonWorksOnTheJvm() throws Exception {
        assertEquals(1, new JSONObject("{\"a\":1}").getInt("a"));
    }
}
