package com.amazoflow.sdk;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import com.amazoflow.sdk.android.ActivityLifecycleTracker;
import com.amazoflow.sdk.android.AndroidDeviceInfo;
import com.amazoflow.sdk.android.IntentCapture;
import com.amazoflow.sdk.android.SharedPrefsKeyValueStore;
import com.amazoflow.sdk.core.AmazoflowCore;
import com.amazoflow.sdk.core.AmazoflowOptions;
import com.amazoflow.sdk.core.AmazoflowRuntime;
import com.amazoflow.sdk.core.Clock;
import com.amazoflow.sdk.core.FileOutboxStore;
import com.amazoflow.sdk.core.FileStateStore;
import com.amazoflow.sdk.core.MemoryOutboxStore;
import com.amazoflow.sdk.core.NativePendingEventSource;
import com.amazoflow.sdk.core.PendingStore;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * The AmazoFlow SDK for Android. Every call is safe at any time: before {@link #initialize} the call is queued and
 * replayed in order. No call throws, and none blocks the caller beyond the synchronous pending-queue write of
 * {@link #handleIntent}.
 *
 * <p>Call {@link #initialize} from {@code Application.onCreate} so that the launch notification is captured
 * before the first activity starts.
 */
public final class Amazoflow {

    /** Guards the fields below. Never held while the runtime runs a call. */
    private static final Object LOCK = new Object();

    private static volatile AmazoflowRuntime runtime = new AmazoflowRuntime();
    /** Runs notification callbacks; null until the main-thread executor is first needed, or set by a test. */
    private static Executor mainExecutor;
    private static AmazoflowNotifications notifications;
    /** The application context, set by {@link #initialize}. Never an Activity. */
    private static Context appContext;
    /** The one pending queue, shared by the capture path and the core's drain so they never race. */
    private static PendingStore pendingStore;
    private static boolean lifecycleRegistered;
    /** The latest intent handed in before {@link #initialize}, captured when it runs. */
    private static Intent heldIntent;
    private static long heldIntentAtMs;
    /** Decides when the core starts. Null until {@link #initialize} runs. Guarded by LOCK. */
    private static LaunchGate launchGate;

    private Amazoflow() {
    }

    /**
     * Starts the SDK with the default options.
     *
     * @param context        any context; the application context is kept
     * @param publishableKey the publishable key
     */
    public static void initialize(Context context, String publishableKey) {
        initialize(context, publishableKey, null);
    }

    /**
     * Starts the SDK. A second call is ignored.
     *
     * @param context        any context; the application context is kept
     * @param publishableKey the publishable key
     * @param options        the options; null means the defaults
     */
    public static void initialize(Context context, String publishableKey, AmazoflowOptions options) {
        try {
            if (context == null) {
                return;
            }
            final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            final Intent held;
            final long heldAt;
            LaunchGate gate;
            synchronized (LOCK) {
                if (launchGate != null) {
                    // A second call: the runtime would ignore it too.
                    return;
                }
                if (appContext == null) {
                    appContext = app;
                }
                held = heldIntent;
                heldAt = heldIntentAtMs;
                heldIntent = null;
                gate = new LaunchGate(handlerMainThread(), new Runnable() {
                    @Override
                    public void run() {
                        runtime.initialize(publishableKey, options, coreFactory(app));
                    }
                });
                launchGate = gate;
            }
            // Capture before the core starts, so its launch drain sees the queued open.
            if (held != null) {
                IntentCapture.capture(held, store(app), heldAt);
            }
            // From Application.onCreate the core waits for the first activity's intent, or 1500 ms. From an
            // Activity, or once an activity has been seen, it starts at once.
            gate.start(app instanceof Application);
            registerLifecycle(app);
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /**
     * Identifies the user. Pass null for {@code traits} when there are none.
     *
     * @param userId the user id
     * @param traits the traits, or null
     */
    public static void identify(String userId, Map<String, Object> traits) {
        try {
            runtime.identify(userId, copy(traits));
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /** Clears the identified user. */
    public static void reset() {
        try {
            runtime.reset();
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /**
     * Records an event.
     *
     * @param name       the event name
     * @param properties the properties, or null
     */
    public static void track(String name, Map<String, Object> properties) {
        try {
            runtime.track(name, copy(properties));
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /**
     * Records user properties.
     *
     * @param properties the properties
     */
    public static void setUserProperties(Map<String, Object> properties) {
        try {
            runtime.setUserProperties(copy(properties));
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /**
     * Sets the push token, or clears it.
     *
     * @param token the token, or null to clear it
     */
    public static void setPushToken(String token) {
        try {
            runtime.setPushToken(token);
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /**
     * Records a screen view.
     *
     * @param route the route
     */
    public static void screenView(String route) {
        try {
            runtime.screenView(route);
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /** Sends queued events now. Returns at once. */
    public static void flush() {
        flush(null);
    }

    /**
     * Sends queued events now. Returns at once.
     *
     * @param onDone run on the sync thread when the flush finishes, or at once when the SDK is disabled; may be null
     */
    public static void flush(Runnable onDone) {
        try {
            runtime.flush(onDone);
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    /**
     * @return the installation id, or null before the SDK has started
     */
    public static String getInstallationId() {
        try {
            return runtime.installationId();
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * @return the notification API: listeners and the launch open
     */
    public static AmazoflowNotifications notifications() {
        synchronized (LOCK) {
            if (notifications == null) {
                notifications = new AmazoflowNotifications(
                        new NotificationDispatcher(NotificationDispatcher.sourceOf(runtime), mainExecutor()));
            }
            return notifications;
        }
    }

    /**
     * Captures a notification open from an intent. Call it from {@code onNewIntent} of the host activity; the launch
     * intent is captured automatically. An intent handed in before {@link #initialize} is held and captured when
     * it runs.
     *
     * @param intent the intent, may be null
     */
    public static void handleIntent(Intent intent) {
        try {
            if (intent == null) {
                return;
            }
            long now = System.currentTimeMillis();
            Context app;
            synchronized (LOCK) {
                if (appContext == null) {
                    heldIntent = intent;
                    heldIntentAtMs = now;
                    return;
                }
                app = appContext;
            }
            IntentCapture.capture(intent, store(app), now);
        } catch (Throwable ignored) {
            // Never throws to the host.
        }
    }

    // --- internals ----------------------------------------------------------------------------------

    /** A shallow copy, so a host that edits its map after the call does not change the queued call. */
    private static Map<String, Object> copy(Map<String, Object> source) {
        return source == null ? null : new HashMap<String, Object>(source);
    }

    /** The pending queue, created once. Safe from any thread. */
    private static PendingStore store(Context app) {
        synchronized (LOCK) {
            if (pendingStore == null) {
                pendingStore = new PendingStore(new SharedPrefsKeyValueStore(app));
            }
            return pendingStore;
        }
    }

    /** Registers the activity tracker once. A non-Application context registers nothing. */
    private static void registerLifecycle(Context app) {
        if (!(app instanceof Application)) {
            return;
        }
        synchronized (LOCK) {
            if (lifecycleRegistered) {
                return;
            }
            lifecycleRegistered = true;
        }
        ((Application) app).registerActivityLifecycleCallbacks(
                new ActivityLifecycleTracker(new ActivityLifecycleTracker.Target() {
                    @Override
                    public void onForeground() {
                        runtime.appDidEnterForeground();
                    }

                    @Override
                    public void onBackground() {
                        runtime.appDidEnterBackground();
                    }

                    @Override
                    public void onIntent(Intent intent) {
                        handleIntent(intent);
                        // After the capture, so the core's launch drain sees this activity's open.
                        LaunchGate gate;
                        synchronized (LOCK) {
                            gate = launchGate;
                        }
                        if (gate != null) {
                            gate.onActivityCreated();
                        }
                    }
                }));
    }

    /** The main-thread scheduler for the launch gate. Created on first use, so the JVM tests never touch Looper. */
    private static LaunchGate.MainThread handlerMainThread() {
        final Handler handler = new Handler(Looper.getMainLooper());
        return new LaunchGate.MainThread() {
            @Override
            public void postDelayed(Runnable r, long delayMs) {
                handler.postDelayed(r, delayMs);
            }

            @Override
            public void remove(Runnable r) {
                handler.removeCallbacks(r);
            }
        };
    }

    /** Builds the production core: file state and outbox under {@code files/amazoflow/}, Android device facts. */
    private static AmazoflowRuntime.CoreFactory coreFactory(final Context app) {
        return new AmazoflowRuntime.CoreFactory() {
            @Override
            public AmazoflowCore create(String publishableKey, AmazoflowOptions options) {
                File dir = new File(app.getFilesDir(), "amazoflow");
                return new AmazoflowCore(publishableKey, options,
                        new FileOutboxStore(new File(dir, "outbox.jsonl"), options.maxQueue,
                                MemoryOutboxStore.DEFAULT_MAX_AGE_MS, Clock.SYSTEM),
                        new FileStateStore(new File(dir, "state.json")),
                        new AndroidDeviceInfo(app),
                        new NativePendingEventSource(store(app)));
            }
        };
    }

    /** The main-thread executor. Created on first use, so the JVM tests never touch the main looper. */
    private static Executor mainExecutor() {
        synchronized (LOCK) {
            if (mainExecutor == null) {
                final Handler handler = new Handler(Looper.getMainLooper());
                mainExecutor = new Executor() {
                    @Override
                    public void execute(Runnable command) {
                        handler.post(command);
                    }
                };
            }
            return mainExecutor;
        }
    }

    /**
     * Test seam: swaps in a runtime and main-thread executor, and forgets the Android state. Package-private.
     *
     * @param rt   the runtime to use
     * @param main the executor that stands for the main thread
     */
    static void installForTest(AmazoflowRuntime rt, Executor main) {
        synchronized (LOCK) {
            runtime = rt;
            mainExecutor = main;
            notifications = null;
            appContext = null;
            heldIntent = null;
            heldIntentAtMs = 0L;
            launchGate = null;
        }
    }

    /**
     * Test seam: starts the runtime with a given core factory, as {@link #initialize} does after its Android work.
     * Package-private.
     *
     * @param publishableKey the publishable key
     * @param options        the options, or null
     * @param factory        builds the core
     */
    static void initializeForTest(String publishableKey, AmazoflowOptions options,
                                  AmazoflowRuntime.CoreFactory factory) {
        runtime.initialize(publishableKey, options, factory);
    }
}
