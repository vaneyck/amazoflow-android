package com.amazoflow.sdk.core;

/**
 * Configuration for the SDK. Port of the Dart {@code options.dart}. Build with {@link Builder}; every field has
 * the Dart default unless set.
 */
public final class AmazoflowOptions {

    /** Base host, without the {@code /api/sdk/v1} suffix. */
    public final String host;

    /** How often queued items are flushed while the app runs, in milliseconds. */
    public final long flushIntervalMs;

    /** Number of queued items that triggers a flush. */
    public final int batchSize;

    /** Maximum number of items kept on disk. */
    public final int maxQueue;

    /** Whether lifecycle events ({@code app_open}, {@code session_start}, ...) are captured automatically. */
    public final boolean autocaptureLifecycle;

    /** Whether {@code screen_view} events are captured automatically. */
    public final boolean autocaptureScreens;

    /** Whether SDK diagnostics are printed. */
    public final boolean debugLogging;

    /** When false the SDK does nothing and sends nothing. */
    public final boolean enabled;

    /** Deep-link allowlist override, or null to use the one cached from {@code /config}. */
    public final DeepLinkAllowlist deepLinkAllowlist;

    /** Wrapper name reported to the backend ({@code sdk.wrapper}). */
    public final String sdkWrapper;

    private AmazoflowOptions(Builder b) {
        this.host = b.host;
        this.flushIntervalMs = b.flushIntervalMs;
        this.batchSize = b.batchSize;
        this.maxQueue = b.maxQueue;
        this.autocaptureLifecycle = b.autocaptureLifecycle;
        this.autocaptureScreens = b.autocaptureScreens;
        this.debugLogging = b.debugLogging;
        this.enabled = b.enabled;
        this.deepLinkAllowlist = b.deepLinkAllowlist;
        this.sdkWrapper = b.sdkWrapper;
    }

    /** Fluent builder. A new builder holds the Dart defaults. */
    public static final class Builder {
        private String host = "https://amazoflow.com";
        private long flushIntervalMs = 30000L;
        private int batchSize = 50;
        private int maxQueue = 10000;
        private boolean autocaptureLifecycle = true;
        private boolean autocaptureScreens = true;
        private boolean debugLogging = false;
        private boolean enabled = true;
        private DeepLinkAllowlist deepLinkAllowlist = null;
        private String sdkWrapper = "android";

        /** Creates a builder with the default options. */
        public Builder() {
        }

        /**
         * @param host base host
         * @return this builder
         */
        public Builder host(String host) {
            this.host = host;
            return this;
        }

        /**
         * @param flushIntervalMs flush interval in milliseconds
         * @return this builder
         */
        public Builder flushIntervalMs(long flushIntervalMs) {
            this.flushIntervalMs = flushIntervalMs;
            return this;
        }

        /**
         * @param batchSize number of queued items that triggers a flush
         * @return this builder
         */
        public Builder batchSize(int batchSize) {
            this.batchSize = batchSize;
            return this;
        }

        /**
         * @param maxQueue maximum number of items kept on disk
         * @return this builder
         */
        public Builder maxQueue(int maxQueue) {
            this.maxQueue = maxQueue;
            return this;
        }

        /**
         * @param autocaptureLifecycle whether lifecycle events are captured automatically
         * @return this builder
         */
        public Builder autocaptureLifecycle(boolean autocaptureLifecycle) {
            this.autocaptureLifecycle = autocaptureLifecycle;
            return this;
        }

        /**
         * @param autocaptureScreens whether screen views are captured automatically
         * @return this builder
         */
        public Builder autocaptureScreens(boolean autocaptureScreens) {
            this.autocaptureScreens = autocaptureScreens;
            return this;
        }

        /**
         * @param debugLogging whether SDK diagnostics are printed
         * @return this builder
         */
        public Builder debugLogging(boolean debugLogging) {
            this.debugLogging = debugLogging;
            return this;
        }

        /**
         * @param enabled when false the SDK does nothing
         * @return this builder
         */
        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        /**
         * @param deepLinkAllowlist allowlist override, or null
         * @return this builder
         */
        public Builder deepLinkAllowlist(DeepLinkAllowlist deepLinkAllowlist) {
            this.deepLinkAllowlist = deepLinkAllowlist;
            return this;
        }

        /**
         * @param sdkWrapper wrapper name reported to the backend
         * @return this builder
         */
        public Builder sdkWrapper(String sdkWrapper) {
            this.sdkWrapper = sdkWrapper;
            return this;
        }

        /**
         * @return the options
         */
        public AmazoflowOptions build() {
            return new AmazoflowOptions(this);
        }
    }
}
