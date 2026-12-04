# amazoflow-android

Native Android SDK for [AmazoFlow](https://amazoflow.com): user identity, events, device profile, durable offline outbox and batch sync, and push-open attribution. Java 17, minSdk 23.

This is the native core. The Flutter plugin in `vaneyck/amazoflow-flutter` will reuse it.

## Status

Work in progress. Ported from the Dart implementation behaviour for behaviour (see `docs/plans/native-port.md` in `amazoflow-flutter`).

| Module | Contents | State |
|---|---|---|
| `:amazoflow-core` | Plain JVM library: UUID, validation, ISO time, state store, outbox, sync client and engine, profile, config client, push payload and pending store | done, JUnit tested |
| `:amazoflow` | Android AAR: platform glue and the `Amazoflow` facade | not yet |

## Install (JitPack)

```kotlin
repositories { maven("https://jitpack.io") }
dependencies { implementation("com.github.vaneyck.amazoflow-android:amazoflow:<tag>") }
```

## Tests

```bash
./gradlew :amazoflow-core:test :amazoflow:assembleRelease
```
