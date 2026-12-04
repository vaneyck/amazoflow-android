package com.amazoflow.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The launch gate: first-activity path, timeout path, exactly-once and the immediate path. No Android. */
class LaunchGateTest {

    /** A main thread that holds delayed tasks until the test runs them. */
    static final class FakeMain implements LaunchGate.MainThread {
        final List<Runnable> delayed = new ArrayList<Runnable>();
        final List<Long> delays = new ArrayList<Long>();

        @Override
        public void postDelayed(Runnable r, long delayMs) {
            delayed.add(r);
            delays.add(delayMs);
        }

        @Override
        public void remove(Runnable r) {
            delayed.remove(r);
        }

        /** Runs every task still scheduled, as the looper would once its delay has passed. */
        void runDelayed() {
            List<Runnable> copy = new ArrayList<Runnable>(delayed);
            delayed.clear();
            for (Runnable r : copy) {
                r.run();
            }
        }
    }

    private FakeMain main;
    private int runs;
    private LaunchGate gate;

    @BeforeEach
    void setUp() {
        main = new FakeMain();
        runs = 0;
        gate = new LaunchGate(main, new Runnable() {
            @Override
            public void run() {
                runs++;
            }
        });
    }

    @Test
    void waitsForTheFirstActivityFromTheApplication() {
        gate.start(true);
        assertEquals(0, runs);
        assertEquals(1, main.delays.size());
        assertEquals(LaunchGate.TIMEOUT_MS, main.delays.get(0).longValue());

        gate.onActivityCreated();
        assertEquals(1, runs);
        assertTrue(main.delayed.isEmpty(), "the timeout is cancelled once the activity arrives");
    }

    @Test
    void timeoutStartsTheCoreWhenNoActivityComes() {
        gate.start(true);
        main.runDelayed();
        assertEquals(1, runs);
    }

    @Test
    void lateFirstActivityAfterTimeoutDoesNotRunItAgain() {
        gate.start(true);
        main.runDelayed();
        gate.onActivityCreated();
        gate.onActivityCreated();
        assertEquals(1, runs);
    }

    @Test
    void runsExactlyOnceWhenTheActivityAndTheTimeoutBothFire() {
        gate.start(true);
        gate.onActivityCreated();
        main.runDelayed();
        gate.onActivityCreated();
        assertEquals(1, runs);
    }

    @Test
    void startFromAnActivityRunsAtOnce() {
        gate.start(false);
        assertEquals(1, runs);
        assertTrue(main.delayed.isEmpty(), "no timeout is scheduled on the immediate path");
    }

    @Test
    void startAfterAnActivityWasSeenRunsAtOnce() {
        gate.onActivityCreated();
        assertEquals(0, runs, "not started yet, so nothing runs");
        gate.start(true);
        assertEquals(1, runs);
        assertTrue(main.delayed.isEmpty());
    }

    @Test
    void startIsIdempotent() {
        gate.start(false);
        gate.start(false);
        gate.start(true);
        assertEquals(1, runs);
    }

    @Test
    void actionFailureIsSwallowed() {
        LaunchGate failing = new LaunchGate(main, new Runnable() {
            @Override
            public void run() {
                throw new IllegalStateException("boom");
            }
        });
        failing.start(false);
        assertFalse(main.delayed.size() > 0);
    }
}
