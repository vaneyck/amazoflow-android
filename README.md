# AmazoFlow Android SDK

Native Android SDK for [AmazoFlow](https://amazoflow.com): user identity, events, a device profile, a durable offline
outbox with batch sync, and push-open attribution. Java 17 source, minSdk 23, compileSdk 36. No dependencies beyond
AndroidX core.

- `Amazoflow` is the single entry point. Every call is safe at any time and never throws.
- Calls made before `initialize` are queued and replayed in order.
- Listeners and callbacks run on the main thread.

## Install

The artifacts are published to GitHub Packages (`com.amazoflow:amazoflow` and `com.amazoflow:amazoflow-core`). The
source is public, but GitHub Packages requires a token with `read:packages` for every download, even from this public
repository. Anonymous requests return 401, so every machine that resolves the artifacts needs such a token.

Building from source needs no token. Clone the repository and run `./gradlew :amazoflow:assembleRelease`, or include
it in your build with `includeBuild`.

```kotlin
repositories {
    google()
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com/vaneyck/amazoflow-android")
        credentials {
            username = providers.gradleProperty("gpr.user").orNull ?: System.getenv("GITHUB_ACTOR")
            password = providers.gradleProperty("gpr.token").orNull ?: System.getenv("GITHUB_TOKEN")
        }
    }
}
dependencies {
    implementation("com.amazoflow:amazoflow:<version>")
}
```

Put `gpr.user` and `gpr.token` in `~/.gradle/gradle.properties` (never in the repository).

**Releasing.** Push a tag such as `v0.1.0`. The Release workflow publishes both modules with that version
(`-PVERSION_NAME=0.1.0`). To publish by hand, use a token with `write:packages` and run
`./gradlew -PVERSION_NAME=0.1.0 :amazoflow-core:publishReleasePublicationToGitHubPackagesRepository :amazoflow:publishReleasePublicationToGitHubPackagesRepository`.

**Local development without a token.** `./gradlew :amazoflow-core:publishReleasePublicationToMavenLocal
:amazoflow:publishReleasePublicationToMavenLocal`, then add `mavenLocal()` to the host's repositories and depend on
`com.amazoflow:amazoflow:0.1.0-SNAPSHOT`.

## Initialize

Call `initialize` from `Application.onCreate`:

```java
public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Amazoflow.initialize(this, "pk_live_...");                  // default options
        // or: Amazoflow.initialize(this, "pk_live_...", options);  // see the options table below
    }
}
```

Register the application in the manifest (`android:name=".App"`). A second `initialize` call is ignored.

### Cold start from a notification

A notification tap that launches the app is captured from the launch activity's intent. When `initialize` runs from
`Application.onCreate`, the core waits for the first activity to be created and its intent captured, or 1500 ms,
whichever comes first. A first activity that arrives after the timeout does not start the core a second time. When
`initialize` runs from an Activity, the core starts at once.

## Identify, track, user properties, screen views, flush

```java
Map<String, Object> traits = new HashMap<>();
traits.put("plan", "pro");
Amazoflow.identify("user-123", traits);       // traits may be null

Map<String, Object> props = new HashMap<>();
props.put("items", 3);
Amazoflow.track("Checkout Started", props);   // properties may be null

Map<String, Object> userProps = new HashMap<>();
userProps.put("favouriteColour", "teal");
Amazoflow.setUserProperties(userProps);
Amazoflow.screenView("/settings");            // manual; honoured with autocaptureScreens
Amazoflow.reset();                            // clears the identified user

Amazoflow.flush();                            // sends the outbox now and returns at once
Amazoflow.flush(() -> { /* runs on the sync thread when the flush finishes */ });

String id = Amazoflow.getInstallationId();    // null before the SDK has started
```

Calling `identify` again with the same user id does nothing. `reset` clears the user id.

## Push token (FCM)

Give the FCM token to the SDK so the device can be reached. Clear it on sign-out with `setPushToken(null)`.

```java
public final class AppMessagingService extends FirebaseMessagingService {
    @Override
    public void onNewToken(String token) {
        Amazoflow.setPushToken(token);
    }
}
```

Also call `Amazoflow.setPushToken(token)` once after you read the token at launch, because `onNewToken` only fires when
the token changes.

## Notification opens

AmazoFlow sends a data message with an `af` key whose value is a JSON string. The SDK reads it from the launch intent
and from `onNewIntent`. The host does two things:

1. Forwards `onNewIntent` to the SDK, so an open while the app is running is captured.
2. Listens for opens, and asks for the launch open.

```java
public final class MainActivity extends Activity {

    private final AmazoflowCore.OpenListener onOpen = open -> {
        // open.nid, open.type, open.actionId, open.deepLink, open.metadata, open.atMillis
        route(open.deepLink);
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Amazoflow.notifications().addOnOpenedListener(onOpen);      // opens while the app runs
        Amazoflow.notifications().getInitialOpen(open -> {          // the launch open, handed out once
            if (open != null) route(open.deepLink);
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Amazoflow.handleIntent(intent);                             // captures the open; listeners then run
    }

    @Override
    protected void onDestroy() {
        Amazoflow.notifications().removeOnOpenedListener(onOpen);
        super.onDestroy();
    }
}
```

`getInitialOpen` waits for the SDK to start, so it may be called before `initialize`. It answers `null` when no
notification launched the app, and the launch open is handed out once. Use it for the launch open. On a cold start the
core starts before your first activity, so the launch open is delivered through `getInitialOpen` and not to listeners
added later. Listeners receive opens that happen while the app is running.

The SDK removes the `af` extra after reading it, so the same tap is not recorded twice. An intent relaunched from
history is ignored.

## Options

`AmazoflowOptions.Builder` (defaults shown):

| Option | Default | Meaning |
|---|---|---|
| `host(String)` | `https://amazoflow.com` | API base URL |
| `flushIntervalMs(long)` | `30000` | Interval between automatic flushes, in ms |
| `batchSize(int)` | `50` | Items per sync request |
| `maxQueue(int)` | `10000` | Outbox capacity; the oldest items are dropped first |
| `autocaptureLifecycle(boolean)` | `true` | Session and foreground/background events |
| `autocaptureScreens(boolean)` | `true` | Automatic screen views |
| `debugLogging(boolean)` | `false` | Logs SDK decisions (debug only) |
| `enabled(boolean)` | `true` | `false` turns the SDK into a no-op: queued calls are dropped |
| `deepLinkAllowlist(DeepLinkAllowlist)` | `null` | Limits which deep links are accepted, by domain and scheme |
| `sdkWrapper(String)` | `android` | Identifies the wrapper SDK on the wire. Internal; the Flutter plugin sets it |

```java
AmazoflowOptions options = new AmazoflowOptions.Builder()
        .flushIntervalMs(60_000L)
        .autocaptureScreens(false)
        .debugLogging(BuildConfig.DEBUG)
        .build();
Amazoflow.initialize(this, "pk_live_...", options);
```

## Behaviour

- **Pre-init queue.** Calls made before `initialize` are queued (up to 1000) with the time of each call, and replayed
  in order once the core starts. With `enabled(false)` the queue is dropped.
- **Offline outbox.** Events and profile updates are written to `files/amazoflow/outbox.jsonl`. Items survive process
  death and are sent when the network returns, with back-off between attempts. Items older than 7 days, or beyond
  `maxQueue`, are dropped oldest first.
- **Batch sync.** A flush runs every `flushIntervalMs` and on `flush()`. Each request carries up to `batchSize` items.
- **Session rules.** A session ends after 30 minutes in the background. The next return to the foreground starts a new
  session. With `autocaptureLifecycle` on, the SDK sends `app_open`, `session_start` and `session_end` events.
- **Profile.** The SDK sends a device profile (platform, OS version, model, locale, time zone, app version, notification
  state, push token). It is re-sent only when it changes.
- **Threading.** Public calls never block the caller; the core runs on its own thread and the network on another.
  Listeners and `getInitialOpen` callbacks run on the main thread. One call is an exception: `handleIntent` writes the
  captured open to the pending queue on the calling thread before it returns, so the open is persisted immediately.
- **No crashes.** The SDK catches and logs its own failures. A host call never throws.

## Known limitation: notification authorization

The profile's `notifications.authorization` is `authorized` or `denied`, taken from `NotificationManagerCompat`.
Android has no `notDetermined` state, so the SDK never reports it. The SDK does not request the `POST_NOTIFICATIONS`
runtime permission; the host app asks for it.

## Module layout

| Module | Contents |
|---|---|
| `:amazoflow-core` | Plain JVM library: UUID, validation, ISO-8601 time, state store, outbox, sync client and engine, profile, config client, push payload parser, pending queue. No Android types. JUnit 5 tests. |
| `:amazoflow` | Android AAR: the `Amazoflow` facade, notification dispatch, `LaunchGate` (cold-start timing), activity lifecycle tracker, intent capture, Android device info and `SharedPreferences` store. |
| `:sample` | Sample app with a plain Activity and programmatic views. Not published. Replace `pk_test_REPLACE_ME` in `SampleApplication` with your key. |

## Build and test

Requires JDK 17 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

```bash
./gradlew :amazoflow-core:test                               # JVM unit tests
./gradlew :amazoflow:testReleaseUnitTest                     # AAR unit tests (JVM, Android stubs)
./gradlew :amazoflow:assembleRelease                         # AAR
./gradlew :sample:assembleDebug                              # sample APK
./gradlew :amazoflow:publishReleasePublicationToMavenLocal   # AAR to ~/.m2 (publish :amazoflow-core too)
```

On a constrained machine add `--max-workers=1 --no-daemon`.
