package com.amazoflow.sdk.android;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.content.Intent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Foreground and background from the started-activity count. Activities are passed as null. */
class ActivityLifecycleTrackerTest {

    /** Records the reports in order. */
    static final class Recorder implements ActivityLifecycleTracker.Target {
        final List<String> events = new ArrayList<String>();

        @Override
        public void onForeground() {
            events.add("foreground");
        }

        @Override
        public void onBackground() {
            events.add("background");
        }

        @Override
        public void onIntent(Intent intent) {
            events.add("intent");
        }
    }

    @Test
    void foregroundOnFirstStartAndBackgroundOnLastStop() {
        Recorder r = new Recorder();
        ActivityLifecycleTracker t = new ActivityLifecycleTracker(r);
        t.onActivityStarted(null);
        t.onActivityStarted(null);
        t.onActivityStopped(null);
        assertEquals(Arrays.asList("foreground"), r.events);

        t.onActivityStopped(null);
        assertEquals(Arrays.asList("foreground", "background"), r.events);
    }

    @Test
    void returningToTheForegroundReportsAgain() {
        Recorder r = new Recorder();
        ActivityLifecycleTracker t = new ActivityLifecycleTracker(r);
        t.onActivityStarted(null);
        t.onActivityStopped(null);
        t.onActivityStarted(null);
        t.onActivityStopped(null);
        assertEquals(Arrays.asList("foreground", "background", "foreground", "background"), r.events);
    }

    @Test
    void aStopWithoutAStartNeverGoesNegative() {
        Recorder r = new Recorder();
        ActivityLifecycleTracker t = new ActivityLifecycleTracker(r);
        t.onActivityStopped(null);
        assertEquals(new ArrayList<String>(), r.events);

        t.onActivityStarted(null);
        assertEquals(Arrays.asList("foreground"), r.events);
    }

    @Test
    void creationWithNoActivityReportsNothing() {
        Recorder r = new Recorder();
        ActivityLifecycleTracker t = new ActivityLifecycleTracker(r);
        t.onActivityCreated(null, null);
        assertEquals(new ArrayList<String>(), r.events);
    }
}
