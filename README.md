# Tripwire

An Android app blocker that limits apps without seeing what you do in them.

When a limit runs out, the app slowly blurs out over a few seconds instead of slamming shut, and a
card tells you when it's available again. When the limit resets or the block ends, the blur lifts
the same way and you can carry on.

## Features

- **App limits:** hourly time, daily time and opens per hour, for single apps or for groups of apps
  that share one limit.
- **Scheduled blocks:** block apps or groups at set times on chosen days, including overnight.
- **Block now:** block apps right away for up to 12 hours. A manual block can't be ended early.
- **Gradual blur:** the blocked app blurs in over a time you choose. Apps opened while already
  blocked blur in within a second.
- **Pause sound:** once the blur is complete, the blocked app is asked to pause its audio.
- **Loosening waits:** making a limit or block weaker while it's in force only applies later, so a
  moment of weakness can't undo it.

## Privacy

- Tripwire only knows which app is open and for how long. It can't read your screen or your
  notifications.
- It has no internet permission, and its data is excluded from backups. Nothing leaves the phone.

## Install

Download the APK from the [Releases](https://github.com/Cuckcoderr/tripwire-app-blocker/releases)
page and open it on your phone. You may need to allow installs from your browser or file manager.

Tripwire needs Android 8.0 or later. The blur effect needs Android 12 or later; older phones get a
plain cover instead.

On first launch it asks for:

| Permission | Why |
|---|---|
| Usage access | To see which app is open and for how long |
| Display over other apps | To draw the blur and the block card |
| Notifications | For the ongoing notification that shows the watcher is running |
| Battery exemption (recommended) | So Android doesn't stop the watcher |

## Build from source

Requirements: JDK 21 and the Android SDK (compile SDK 37.1).

```sh
./gradlew assembleDebug      # debug APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest  # unit tests
```

Release builds are signed only when the Gradle property `tripwire.keystore` points to a
properties file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, for example in
`~/.gradle/gradle.properties`. Without it, `assembleRelease` produces an unsigned APK.

Built with Kotlin, Jetpack Compose, Hilt, Room and DataStore.

## License

[MIT](LICENSE)
