package com.amazoflow.sample;

import android.app.Application;

import com.amazoflow.sdk.Amazoflow;

/**
 * Starts the SDK in {@link #onCreate}, so the launch notification is captured before the first activity starts.
 */
public final class SampleApplication extends Application {

    /** Replace with your publishable key from the AmazoFlow dashboard. */
    static final String PUBLISHABLE_KEY = "pk_test_REPLACE_ME";

    @Override
    public void onCreate() {
        super.onCreate();
        Amazoflow.initialize(this, PUBLISHABLE_KEY);
    }
}
