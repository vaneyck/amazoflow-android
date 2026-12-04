package com.amazoflow.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.amazoflow.sdk.core.AmazoflowCore;
import com.amazoflow.sdk.core.AmazoflowOptions;
import com.amazoflow.sdk.core.AmazoflowRuntime;
import com.amazoflow.sdk.core.Backoff;
import com.amazoflow.sdk.core.Clock;
import com.amazoflow.sdk.core.HttpResult;
import com.amazoflow.sdk.core.HttpTransport;
import com.amazoflow.sdk.core.MemoryOutboxStore;
import com.amazoflow.sdk.core.MemoryStateStore;
import com.amazoflow.sdk.core.RawDeviceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The public facade over the runtime: queuing before initialize, replay order, one core per start, the disabled SDK
 * and null-safety. Runs the real runtime and a real core with direct executors, so every call is synchronous.
 */
class AmazoflowFacadeTest {

    private static final String KEY = "pk_test_abcdefghijklmnopqrstuvwx";
    /** 2026-12-02T12:00:00.000Z. */
    private static final long START = 1796212800000L;

    private static final Executor DIRECT = new Executor() {
        @Override
        public void execute(Runnable command) {
            command.run();
        }
    };

    private MemoryOutboxStore outbox;
    private AtomicInteger built;

    @BeforeEach
    void setUp() {
        Amazoflow.installForTest(new AmazoflowRuntime(new Clock() {
            @Override
            public long nowMillis() {
                return START;
            }
        }), DIRECT);
        outbox = new MemoryOutboxStore();
        built = new AtomicInteger();
    }

    private static AmazoflowOptions quiet() {
        return new AmazoflowOptions.Builder().autocaptureLifecycle(false).autocaptureScreens(false).build();
    }

    /** A factory whose core writes into the test's outbox. Counts how many cores were built. */
    private AmazoflowRuntime.CoreFactory factory() {
        return new AmazoflowRuntime.CoreFactory() {
            @Override
            public AmazoflowCore create(String publishableKey, AmazoflowOptions options) {
                built.incrementAndGet();
                return newCore(publishableKey, options, outbox);
            }
        };
    }

    private static AmazoflowCore newCore(String key, AmazoflowOptions options, MemoryOutboxStore outbox) {
        final AtomicInteger ids = new AtomicInteger();
        HttpTransport offline = new HttpTransport() {
            @Override
            public HttpResult send(com.amazoflow.sdk.core.HttpRequest request) throws IOException {
                throw new IOException("offline");
            }
        };
        return new AmazoflowCore(key, options, outbox, new MemoryStateStore(),
                new com.amazoflow.sdk.core.DeviceInfoSource() {
                    @Override
                    public RawDeviceInfo read() {
                        return RawDeviceInfo.empty();
                    }
                },
                offline,
                new Clock() {
                    @Override
                    public long nowMillis() {
                        return START;
                    }
                },
                new AmazoflowCore.UuidSource() {
                    @Override
                    public String next() {
                        return "uuid-" + ids.incrementAndGet();
                    }
                },
                new com.amazoflow.sdk.core.TimerFactory() {
                    @Override
                    public com.amazoflow.sdk.core.Cancellable schedule(long delayMs, Runnable fire) {
                        return new com.amazoflow.sdk.core.Cancellable() {
                            @Override
                            public void cancel() {
                            }
                        };
                    }
                },
                new Backoff(), null, DIRECT, DIRECT);
    }

    /** Item labels in outbox order: the kind, or the event name for events. */
    private List<String> labels() {
        List<String> out = new ArrayList<String>();
        for (JSONObject item : outbox.peek(1000)) {
            if ("event".equals(item.opt("kind"))) {
                out.add(String.valueOf(item.opt("name")));
            } else {
                out.add(String.valueOf(item.opt("kind")));
            }
        }
        return out;
    }

    @Test
    void callsBeforeInitializeAreQueuedAndReplayedInOrder() {
        Amazoflow.identify("user-1", null);
        Amazoflow.track("First", null);
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("a", 1);
        Amazoflow.track("Second", props);

        assertNull(Amazoflow.getInstallationId());
        assertEquals(0, outbox.count());

        Amazoflow.initializeForTest(KEY, quiet(), factory());

        assertEquals(1, built.get());
        assertEquals(java.util.Arrays.asList("identify", "First", "Second"), labels());
        assertNotNull(Amazoflow.getInstallationId());
    }

    @Test
    void callsAfterInitializeGoStraightThrough() {
        Amazoflow.initializeForTest(KEY, quiet(), factory());
        Amazoflow.track("Live", null);
        Amazoflow.track("Again", null);
        assertEquals(java.util.Arrays.asList("Live", "Again"), labels());
    }

    @Test
    void secondInitializeIsIgnored() {
        Amazoflow.initializeForTest(KEY, quiet(), factory());
        Amazoflow.initializeForTest(KEY, quiet(), factory());
        assertEquals(1, built.get());
    }

    @Test
    void disabledSdkDropsQueuedFlushCallbacksAndIgnoresLaterCalls() {
        final List<Boolean> ran = new ArrayList<Boolean>();
        Amazoflow.track("early", null);
        Amazoflow.flush(new Runnable() {
            @Override
            public void run() {
                ran.add(Boolean.TRUE);
            }
        });
        assertTrue(ran.isEmpty());

        AmazoflowOptions disabled = new AmazoflowOptions.Builder().enabled(false).build();
        Amazoflow.initializeForTest(KEY, disabled, factory());

        assertEquals(1, ran.size(), "a dropped flush must still call back");
        assertEquals(0, built.get());
        Amazoflow.track("later", null);
        assertEquals(0, outbox.count());
        assertNull(Amazoflow.getInstallationId());
    }

    @Test
    void flushAfterInitializeCallsNoErrorAndCallbacksAreAccepted() {
        Amazoflow.initializeForTest(KEY, quiet(), factory());
        Amazoflow.flush();
        Amazoflow.flush(null);
        Amazoflow.flush(new Runnable() {
            @Override
            public void run() {
            }
        });
    }

    @Test
    void nullArgumentsNeverThrow() {
        Amazoflow.identify(null, null);
        Amazoflow.reset();
        Amazoflow.track(null, null);
        Amazoflow.setUserProperties(null);
        Amazoflow.setPushToken(null);
        Amazoflow.setPushToken("token");
        Amazoflow.screenView(null);
        Amazoflow.flush(null);
        Amazoflow.handleIntent(null);
        Amazoflow.initialize(null, KEY);
        Amazoflow.initialize(null, KEY, null);

        Amazoflow.initializeForTest(KEY, quiet(), factory());
        Amazoflow.track(null, null);
        Amazoflow.setUserProperties(null);
        Amazoflow.handleIntent(null);
        assertTrue(built.get() <= 1);
    }

    @Test
    void facadeNotificationsAreAvailableWithoutAnActivity() {
        assertNotNull(Amazoflow.notifications());
    }
}
