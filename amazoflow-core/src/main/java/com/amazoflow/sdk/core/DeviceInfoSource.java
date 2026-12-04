package com.amazoflow.sdk.core;

/** Reads device facts. Never throws: failures give a {@link RawDeviceInfo} with null fields. */
public interface DeviceInfoSource {
    RawDeviceInfo read();
}
