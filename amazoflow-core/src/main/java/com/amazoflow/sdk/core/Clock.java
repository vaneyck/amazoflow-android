package com.amazoflow.sdk.core;

/** Source of the current time; injected so tests control it. */
public interface Clock {
    long nowMillis();

    /** Production clock. */
    Clock SYSTEM = System::currentTimeMillis;
}
