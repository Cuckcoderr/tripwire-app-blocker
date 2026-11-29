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
- **Gradual blur:** the blocked app blurs in over a time you choose, and keeps running and
  playing underneath. You can still use it for the first half of the blur-in. Apps opened while
  already blocked blur in within a second.
- **Pause sound:** once the blur is complete, the blocked app is asked to pause its audio.
- **Fair start:** a limit you add counts only the use after you add it, so it never blocks at
  once. Changing an existing limit still counts the whole hour or day.
- **Loosening waits:** making a limit or block weaker while it's in force only applies later, so a
  moment of weakness can't undo it.

## Privacy

- Tripwire only knows which app is open and for how long. It can't read your screen or your
  notifications.
- It has no internet permission, and its data is excluded from backups. Nothing leaves the phone.

## Install

Download the APK from the [Releases](https://github.com/Cuckcoderr/tripwire-app-blocker/releases)
page and open it on your phone. You may need to allow installs from your browser or file manager.

Tripwire needs Android 8.0 or later. The real see-through blur is drawn by Android itself, so it
needs Android 12 or later and a phone where window blur is turned on. Battery saver turns it off,
and some phone makers ship it off. Then Tripwire draws a frosted cover in the app's colours
instead, which fades in the same way. Settings > Blur shows which one your phone gets, has a
Preview button, and explains how to turn the real blur on where the phone allows it.

Android 13 and later block "Usage access" and "Display over other apps" for apps installed from an
APK. When you tap Grant, Tripwire shows the steps to allow them: try the setting once in App info,
tap ⋮ > Allow restricted settings, then grant both.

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
