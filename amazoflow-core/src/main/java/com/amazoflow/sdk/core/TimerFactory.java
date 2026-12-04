package com.amazoflow.sdk.core;

/** Schedules one-shot tasks; injected so tests can fire them by hand. */
public interface TimerFactory {
    Cancellable schedule(long delayMs, Runnable fire);
}
