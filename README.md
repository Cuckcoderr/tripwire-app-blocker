# Tripwire

An Android app blocker that limits apps without seeing what you do in them.

When a limit runs out, the app slowly blurs out over a few seconds instead of slamming shut, and a
card tells you when it's available again. When the limit resets or the block ends, the blur lifts
the same way and you can carry on.

## Features

- **App limits:** hourly time, daily time and opens per hour. A group applies its configured limits
  to each member app individually.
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
- **Day start:** choose when daily limits reset. A change takes effect at the next reset under
  the old schedule, with a fresh allowance from that moment. The following reset uses the new time.
- **Optional multi-window blocking:** apply your rules to visible Android app windows, including split
  screen and picture-in-picture. Only blocked windows are covered.

## Privacy

- Standard blocking uses app identity and usage time. Display over other apps lets Tripwire draw a cover.
- Optional multi-window blocking uses Android Accessibility to identify visible apps and locate their
  windows. Android grants this service access to window content. Tripwire uses app package names,
  window bounds, and picture-in-picture status. It does not read or store screen text, typed input,
  screenshots, or notifications.
- Rules and usage data stay on the device. Tripwire has no internet permission, and its data is
  excluded from backups.

## Install

Tripwire needs Android 8.0 or later.

1. On your phone, open the [latest release](https://github.com/Cuckcoderr/tripwire-app-blocker/releases/latest)
   and download **`tripwire-<version>.apk`**. The `-debug.apk` is a test build: don't install it
   unless you're developing Tripwire.
2. Open the downloaded file and tap **Install**. If Android asks, allow installs from your browser
   or file manager.
3. Open Tripwire and grant the permissions it asks for (see below).

**Updating:** open the newer `tripwire-<version>.apk` and tap **Update** while Tripwire is still
installed. Your settings, app limits, groups, and blocks carry over. Uninstalling Tripwire erases
its locally saved data.

### Permissions

| Permission | Why |
|---|---|
| Usage access (required) | To see which app is open and for how long |
| Display over other apps (required) | To draw the blur and the block card |
| Notifications (recommended) | For the ongoing notification that shows the watcher is running |
| Android battery exemption (recommended) | Helps the watcher keep running |
| Accessibility (optional) | Applies limits and blocks to visible Android app windows |

**"Restricted setting" on Android 13 and later:** Android blocks Usage access and Display over
other apps for apps installed from an APK. When you tap Grant, Tripwire shows these steps with an
animation:

1. In Tripwire's App info, open **Advanced** (if you see it) and tap **Display over other apps**.
   Android shows "Restricted setting". Tap **OK**.
2. Back in App info, tap **⋮** at the top right.
3. Tap **Allow restricted settings** and confirm with your PIN, pattern or fingerprint.
4. Go back to Tripwire and tap **Grant** on both permissions. They turn on now.

### Background protection

In **Settings → Protection health**, check whether the watcher is running and whether Android
reported a usage-query or overlay failure. On Nothing OS and other phones with additional battery
controls, use **Open battery settings**, then look for **App battery usage**. Choose **Always active**,
**Unrestricted**, or **No restrictions** if offered. Allow Autostart if your phone has that option.
The Android battery exemption applies to the system power allowlist. Your phone manages its own
battery mode separately.

Usage polling pauses when the display is off or dozing, including Always On Display, and resumes
when the display becomes interactive.

### Split screen and picture-in-picture

In Tripwire Settings, tap **Enable** next to **Block in split screen and picture-in-picture**. Read
the permission notice, then enable the Tripwire service in Android Accessibility settings. If Android
reports a restricted setting after APK installation, use **Allow restricted settings** in Tripwire's
App info, then return to Accessibility settings. You can disable the service there any time.

In this mode, each visible app uses its own allowance, and a blocked window gets an opaque cover.
System picture-in-picture controls remain accessible. Tripwire blocks at the app level, so a
mini-player embedded inside an app follows that app's rules.

### Blur

The real see-through blur is drawn by Android itself, so it needs Android 12 or later and a phone
with window blur turned on. Battery saver turns it off, and some phone makers ship it off. Then
Tripwire draws a frosted cover in the app's colours instead, which fades in the same way.
**Settings > Blur** shows which one your phone gets and has a Preview button. If your phone
supports blur but has it off, it also explains how to turn it on: show Developer options (tap
Build number 7 times in About phone), turn on "Allow window-level blurs", then you can turn
Developer options off again.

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
