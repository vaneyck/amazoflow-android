package com.amazoflow.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.amazoflow.sdk.core.AmazoflowCore;
import com.amazoflow.sdk.core.AmazoflowRuntime;
import com.amazoflow.sdk.core.NotificationOpen;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.Test;

/** Main-thread delivery of opens and the launch open. The main thread is a recording executor that the test drains. */
class NotificationDispatcherTest {

    private static final String NID = "n_abcdefghijklmnopqrst";

    private static NotificationOpen open() {
        return new NotificationOpen(NID, "opened", 1796212800000L, null, "app://x", null);
    }

    /** Queues tasks until the test runs them, standing for the main looper. */
    static final class RecordingExecutor implements Executor {
        final List<Runnable> tasks = new ArrayList<Runnable>();

        @Override
        public synchronized void execute(Runnable command) {
            tasks.add(command);
        }

        /** Runs queued tasks in order, including any queued while running. */
        void runAll() {
            while (true) {
                Runnable next;
                synchronized (this) {
                    if (tasks.isEmpty()) {
                        return;
                    }
                    next = tasks.remove(0);
                }
                next.run();
            }
        }
    }

    /** Stands for the runtime: records registrations and emits opens the way the core does. */
    static final class FakeSource implements NotificationDispatcher.Source {
        final List<AmazoflowCore.OpenListener> added = new ArrayList<AmazoflowCore.OpenListener>();
        final List<AmazoflowCore.OpenListener> removed = new ArrayList<AmazoflowCore.OpenListener>();
        NotificationOpen launch;
        int initialRequests;

        @Override
        public void addOpenedListener(AmazoflowCore.OpenListener listener) {
            added.add(listener);
        }

        @Override
        public void removeOpenedListener(AmazoflowCore.OpenListener listener) {
            removed.add(listener);
        }

        @Override
        public void getInitialOpen(AmazoflowRuntime.Callback<NotificationOpen> callback) {
            initialRequests++;
            callback.onResult(launch);
        }

        /** Delivers an open the way the core does: on the calling thread, to every registered listener. */
        void emit(NotificationOpen open) {
            for (AmazoflowCore.OpenListener l : new ArrayList<AmazoflowCore.OpenListener>(added)) {
                if (!containsSame(removed, l)) {
                    l.onOpened(open);
                }
            }
        }

        private static boolean containsSame(List<AmazoflowCore.OpenListener> list, Object o) {
            for (Object x : list) {
                if (x == o) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Records every open a host listener receives. */
    static final class Recorder implements AmazoflowCore.OpenListener {
        final List<NotificationOpen> seen = new ArrayList<NotificationOpen>();

        @Override
        public void onOpened(NotificationOpen open) {
            seen.add(open);
        }
    }

    @Test
    void listenerRunsOnTheMainThreadNotWhenTheCoreDelivers() {
        FakeSource source = new FakeSource();
        RecordingExecutor main = new RecordingExecutor();
        NotificationDispatcher d = new NotificationDispatcher(source, main);
        Recorder listener = new Recorder();
        d.add(listener);

        source.emit(open());
        assertTrue(listener.seen.isEmpty(), "core delivery must be posted, not run inline");

        main.runAll();
        assertEquals(1, listener.seen.size());
        assertEquals(NID, listener.seen.get(0).nid);
    }

    @Test
    void addingTheSameListenerTwiceRegistersItOnce() {
        FakeSource source = new FakeSource();
        RecordingExecutor main = new RecordingExecutor();
        NotificationDispatcher d = new NotificationDispatcher(source, main);
        Recorder listener = new Recorder();
        d.add(listener);
        d.add(listener);

        assertEquals(1, source.added.size());
        source.emit(open());
        main.runAll();
        assertEquals(1, listener.seen.size());
    }

    @Test
    void removeStopsDeliveryEvenForAnOpenAlreadyPostedToMain() {
        FakeSource source = new FakeSource();
        RecordingExecutor main = new RecordingExecutor();
        NotificationDispatcher d = new NotificationDispatcher(source, main);
        Recorder listener = new Recorder();
        d.add(listener);

        source.emit(open());
        d.remove(listener);
        main.runAll();

        assertTrue(listener.seen.isEmpty());
        assertEquals(1, source.removed.size());
        assertSame(source.added.get(0), source.removed.get(0));
    }

    @Test
    void removingAnUnknownOrNullListenerIsIgnored() {
        FakeSource source = new FakeSource();
        NotificationDispatcher d = new NotificationDispatcher(source, new RecordingExecutor());
        d.remove(new Recorder());
        d.remove(null);
        assertTrue(source.removed.isEmpty());
    }

    @Test
    void addingNullIsIgnored() {
        FakeSource source = new FakeSource();
        NotificationDispatcher d = new NotificationDispatcher(source, new RecordingExecutor());
        d.add(null);
        assertTrue(source.added.isEmpty());
    }

    @Test
    void reAddingAfterRemoveRegistersAgain() {
        FakeSource source = new FakeSource();
        RecordingExecutor main = new RecordingExecutor();
        NotificationDispatcher d = new NotificationDispatcher(source, main);
        Recorder listener = new Recorder();
        d.add(listener);
        d.remove(listener);
        d.add(listener);

        source.emit(open());
        main.runAll();
        assertEquals(1, listener.seen.size());
    }

    @Test
    void aFailingListenerDoesNotStopTheOthers() {
        FakeSource source = new FakeSource();
        RecordingExecutor main = new RecordingExecutor();
        NotificationDispatcher d = new NotificationDispatcher(source, main);
        AmazoflowCore.OpenListener failing = new AmazoflowCore.OpenListener() {
            @Override
            public void onOpened(NotificationOpen open) {
                throw new IllegalStateException("host bug");
            }
        };
        Recorder healthy = new Recorder();
        d.add(failing);
        d.add(healthy);

        source.emit(open());
        main.runAll();
        assertEquals(1, healthy.seen.size());
    }

    @Test
    void initialOpenIsDeliveredOnTheMainThread() {
        FakeSource source = new FakeSource();
        source.launch = open();
        RecordingExecutor main = new RecordingExecutor();
        NotificationDispatcher d = new NotificationDispatcher(source, main);
        final List<NotificationOpen> got = new ArrayList<NotificationOpen>();

        d.getInitialOpen(new AmazoflowRuntime.Callback<NotificationOpen>() {
            @Override
            public void onResult(NotificationOpen value) {
                got.add(value);
            }
        });
        assertEquals(1, source.initialRequests);
        assertTrue(got.isEmpty(), "the callback must be posted to main");

        main.runAll();
        assertEquals(1, got.size());
        assertEquals(NID, got.get(0).nid);
    }

    @Test
    void initialOpenIsNullWhenNoNotificationLaunchedTheApp() {
        FakeSource source = new FakeSource();
        RecordingExecutor main = new RecordingExecutor();
        NotificationDispatcher d = new NotificationDispatcher(source, main);
        final List<NotificationOpen> got = new ArrayList<NotificationOpen>();
        d.getInitialOpen(new AmazoflowRuntime.Callback<NotificationOpen>() {
            @Override
            public void onResult(NotificationOpen value) {
                got.add(value);
            }
        });
        main.runAll();
        assertEquals(1, got.size());
        assertNull(got.get(0));
    }

    @Test
    void aFailingInitialOpenCallbackIsSwallowed() {
        FakeSource source = new FakeSource();
        source.launch = open();
        RecordingExecutor main = new RecordingExecutor();
        NotificationDispatcher d = new NotificationDispatcher(source, main);
        d.getInitialOpen(new AmazoflowRuntime.Callback<NotificationOpen>() {
            @Override
            public void onResult(NotificationOpen value) {
                throw new IllegalStateException("host bug");
            }
        });
        main.runAll();
        assertFalse(main.tasks.size() > 0);
    }

    @Test
    void nullInitialOpenCallbackIsIgnored() {
        FakeSource source = new FakeSource();
        NotificationDispatcher d = new NotificationDispatcher(source, new RecordingExecutor());
        d.getInitialOpen(null);
        assertEquals(0, source.initialRequests);
    }
}
