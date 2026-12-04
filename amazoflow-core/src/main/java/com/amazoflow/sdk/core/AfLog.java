package com.amazoflow.sdk.core;

/**
 * Minimal logger gated by {@code debugLogging}. Port of the Dart {@code log.dart}. Messages are prefixed with
 * {@code [amazoflow] }. A failing sink never propagates an exception to the caller.
 */
public final class AfLog {

    /** Receives formatted log lines. */
    public interface Sink {
        /**
         * Logs one line.
         *
         * @param message the formatted line
         */
        void log(String message);
    }

    private static final Sink STDOUT = new Sink() {
        @Override
        public void log(String message) {
            System.out.println(message);
        }
    };

    private final boolean enabled;
    private final Sink sink;

    /**
     * Creates a logger.
     *
     * @param enabled whether {@link #d(String)} emits anything
     * @param sink    receives the lines; null means standard output
     */
    public AfLog(boolean enabled, Sink sink) {
        this.enabled = enabled;
        this.sink = sink == null ? STDOUT : sink;
    }

    /**
     * Creates a logger that writes to standard output.
     *
     * @param enabled whether {@link #d(String)} emits anything
     */
    public AfLog(boolean enabled) {
        this(enabled, null);
    }

    /**
     * Emits a debug line when the logger is enabled.
     *
     * @param message the message, without prefix
     */
    public void d(String message) {
        if (!enabled) {
            return;
        }
        try {
            sink.log("[amazoflow] " + message);
        } catch (RuntimeException ignored) {
            // Logging must never break the SDK.
        }
    }
}
