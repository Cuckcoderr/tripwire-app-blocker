# Tripwire

Tripwire is an Android app blocker for setting time limits, planning blocks, and starting a focus
session on demand. When a limit runs out, Tripwire gradually covers the app and tells you when
it will be available again. Rules and usage data stay on your phone.

## What's new

- **Focus presets and Quick Settings.** Open **Status → Focus presets** to save a set of apps or
  groups and a duration. Tap **Add Quick Settings tile** where available, or add **Tripwire Focus**
  from the Android Quick Settings editor. The tile opens your presets. Once you confirm a session,
  its block runs for the full duration.
- **Shared group budgets.** In **App limits**, create or edit a group and set a shared hourly or
  daily budget. For example, three apps can draw from one 30-minute daily allowance. Shared budgets
  apply alongside individual limits. Simultaneous use of two group members counts once toward
  their shared budget.
- **Split-screen blocking.** On Android 10 and later, Tripwire checks both panes when Android
  reports both apps as active. A blocked pane triggers a cover across the full display. Detection
  depends on the activity events the device reports.
- **Picture-in-picture settings.** Open an app's limits page and tap **Manage picture-in-picture**
  to find its Android setting. Turning off PiP there applies all day. Tripwire provides directions
  on devices that cannot open the setting directly.

## Install or update

Tripwire supports Android 8.0 and later. Get the signed **`tripwire-<version>.apk`** for everyday use.
The **`tripwire-<version>-debug.apk`** has a separate signing key and is intended for test devices.
[Latest GitHub release](https://github.com/Cuckcoderr/tripwire-app-blocker/releases/latest)

1. Open the signed APK on your phone and tap **Install** or **Update**. If prompted, allow your
   browser or file manager to install apps.
2. Open Tripwire and grant **Usage access** and **Display over other apps** when prompted. These
   permissions let Tripwire identify active apps and draw the blocking cover.

Install the signed update over the existing signed app to keep your settings, limits, groups,
and blocks. Uninstalling Tripwire erases its saved data.

| Android access | What Tripwire uses it for |
| --- | --- |
| Usage access | Identify active apps and measure their usage |
| Display over other apps | Draw the cover and blocking card |
| Notifications, recommended | Show whether protection is running |
| Battery optimization exemption, recommended | Help Android keep protection running |

If Android 13 or later shows **Restricted setting**, long-press Tripwire's icon and open
**App info → ⋮ → Allow restricted settings**. Confirm with your device lock, then return to Tripwire
to grant access.
The setup screen includes a walkthrough for phones that show this restriction.

## Using Tripwire

- **App limits.** Set time per hour, time per day, or opens per hour. A new limit counts use from
  the time you save it. Changes that weaken an active restriction can wait until it resets.
- **Scheduled blocks.** Pick apps or groups, days, and a time range. Schedules can run overnight.
- **Block now.** Start a one-off block for up to 12 hours. It runs for the full duration.
- **Day start.** Choose when daily limits reset. A new reset time takes effect at the next reset
  under the previous setting. That reset starts a fresh allowance.
- **Blocking cover.** Adjust how quickly the cover appears in **Settings**. Opening an app while
  it's already blocked brings up the cover faster. The **Blur** preview shows what your phone
  supports. Android's see-through window blur is available on compatible Android 12 and later
  devices. Tripwire uses a frosted cover when window blur is unavailable.
- **Media audio.** With **Block media audio** on, Tripwire requests audio focus once the cover is
  in place. Android 12 and later can fade eligible media. On earlier versions the player needs to
  honor the focus request. Audio focus is shared and can also affect background media.

### Background protection

Open **Settings → Protection health** to check whether protection is running and whether Android
reported a usage-access or overlay problem. On Nothing OS and other phones with extra battery
controls, use **Open battery settings** and choose **Always active**, **Unrestricted**, or **No
restrictions** if offered. Enable Autostart where the phone provides that option. The phone's battery
mode is separate from Android's battery optimization exemption.

Tripwire pauses usage polling while the display is off or dozing, including Always On Display, and
resumes when the display is interactive.

## Privacy

Tripwire uses app identity and usage time for blocking. Android draws the blur. The app works
without Accessibility access, and the Quick Settings tile uses the same permissions as the app.
Rules, presets, and usage history are stored locally and excluded from backup and device transfer.
Tripwire has no internet permission.

## Build from source

Use JDK 21 and Android compile SDK 37.1.

```sh
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

The APKs are written to `app/build/outputs/apk/`. To sign the release, set the Gradle property
`tripwire.keystore` to a local properties file containing `storeFile`, `storePassword`, `keyAlias`,
and `keyPassword`. Keep the signing files and passwords outside the repository.

Built with Kotlin, Jetpack Compose, Hilt, Room, and DataStore. [MIT license](LICENSE)
