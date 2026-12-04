package com.amazoflow.sdk.android;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;

/**
 * Counts started activities to tell foreground from background, and passes each activity's launch intent on
 * for notification capture. Holds no Activity reference. Callbacks never throw into the host.
 */
public final class ActivityLifecycleTracker implements Application.ActivityLifecycleCallbacks {

    /** Receives the tracker's reports. */
    public interface Target {
        /** The first activity started: the app is in the foreground. */
        void onForeground();

        /** The last started activity stopped: the app is in the background. */
        void onBackground();

        /**
         * An activity was created. Its intent may carry a notification open.
         *
         * @param intent the activity's intent, may be null
         */
        void onIntent(Intent intent);
    }

    private final Target target;
    /** Started activities, never below zero. Guarded by this. */
    private int started;

    /**
     * @param target receives the reports
     */
    public ActivityLifecycleTracker(Target target) {
        this.target = target;
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
        if (activity == null) {
            return;
        }
        try {
            target.onIntent(activity.getIntent());
        } catch (Throwable ignored) {
            // Never throws into the host.
        }
    }

    @Override
    public void onActivityStarted(Activity activity) {
        boolean first;
        synchronized (this) {
            first = started == 0;
            started++;
        }
        if (first) {
            try {
                target.onForeground();
            } catch (Throwable ignored) {
                // Never throws into the host.
            }
        }
    }

    @Override
    public void onActivityStopped(Activity activity) {
        boolean last;
        synchronized (this) {
            if (started == 0) {
                return;
            }
            started--;
            last = started == 0;
        }
        if (last) {
            try {
                target.onBackground();
            } catch (Throwable ignored) {
                // Never throws into the host.
            }
        }
    }

    @Override
    public void onActivityResumed(Activity activity) {
    }

    @Override
    public void onActivityPaused(Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
    }
}
