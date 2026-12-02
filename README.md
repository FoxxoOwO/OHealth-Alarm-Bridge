# OHealth Alarm Bridge

**LSPosed module enabling two-way alarm synchronization between Samsung (and other non-OPPO Android) phones and OnePlus Watch (Wear OS) via international OHealth.**

OHealth gates watch alarm synchronization behind private ColorOS APIs. On non-OPPO ROMs such as Samsung One UI, Xiaomi HyperOS, Honor MagicOS, or AOSP/Pixel, phone alarms do not ring on the watch and watch actions are ignored. OHealth Alarm Bridge restores this integration at runtime via LSPosed without modifying or repackaging OHealth or your Clock app.

| | |
|---|---|
| Framework | [LSPosed](https://github.com/LSPosed/LSPosed) (libxposed API 101/102, built-in static scope) |
| Target App | International OHealth `com.heytap.health.international` 5.1.x (also supports CN `com.heytap.health` 6.7.x–6.11.x) |
| Tested Setup | Samsung phone (One UI / Android 17) + OnePlus Watch (Wear OS) + Samsung Clock `com.sec.android.app.clockpackage` |
| Requirements | Android 8.0+, Root + LSPosed |
| Download | [Latest Release](https://github.com/FoxxoOwO/OHealth-Alarm-Bridge/releases/latest) |

## Features

- **Phone → Watch Alarm Ringing**: Forwards firing phone alarms to your OnePlus Watch via OHealth's native alarm protocol (`PlatformClockInfo` / `AlarmDataController`).
- **Watch → Phone Dismiss & Snooze**: Tapping **Dismiss** or **Snooze** on the watch stops or snoozes the alarm on the phone — including Samsung Clock on both the unlocked popup and the lockscreen.
- **Phone → Watch Stop Sync**: Dismissing or snoozing an alarm on the phone immediately cancels the alert on the watch.
- **False Re-ring Filtering**: Ignores snoozed, upcoming, and missed alarm status notifications as well as group summaries so snoozing never triggers a phantom second ring.
- **Universal Clock Detection**: Matches `notification.category == alarm` by default and includes configurable package whitelisting in the UI (`com.sec.android.app.clockpackage`, `com.google.android.deskclock`, `com.android.deskclock`, `com.hihonor.deskclock`).
- **Brand Gate**: Automatically stays idle on OPPO / OnePlus / realme devices where native ColorOS sync is already present.

## Requirements

1. A rooted Android 8.0+ phone with **LSPosed** installed.
2. International **OHealth** (`com.heytap.health.international` 5.1.x) paired with your OnePlus Watch (Wear OS).
3. **Notification Access** granted to OHealth in Android Settings.

## Installation

1. Download `OHealth-Alarm-Bridge-v2.43.apk` from [Releases](https://github.com/FoxxoOwO/OHealth-Alarm-Bridge/releases) and install it.
2. Open **LSPosed Manager** and enable **OHealth Alarm Bridge**.
3. Ensure the module scope includes:
   - `com.heytap.health.international`
   - `com.sec.android.app.clockpackage` *(required on Samsung devices so watch Dismiss/Snooze can control Samsung Clock reliably without Android background activity restrictions)*
4. Force-stop **OHealth** and **Clock** (or restart them) — no full device reboot is required.
5. Grant **Notification Access** to **OHealth** (`Settings → Apps → Special access → Notification access`).
6. Open the **OHealth Alarm Bridge** app, verify settings, tap **Save & Apply**, and reconnect the watch Bluetooth connection once if needed.

## Troubleshooting

Open **OHealth Alarm Bridge → Status → Runtime Status** or **Module Logs** to inspect hook injection and recent alarm events.

- **No runtime status recorded**: Verify LSPosed scope includes `com.heytap.health.international` (and `com.sec.android.app.clockpackage` on Samsung) and force-stop/reopen OHealth.
- **Alarms don't ring on watch**: Confirm OHealth has **Notification Access** and check battery optimization settings so OHealth is not killed in the background.
- **Live logcat**:

```bash
adb logcat -s OHealthBridge OHealthBridge.Alarm OHealthBridge.ClockLink
```

## Building from Source

No Gradle is required — the project builds directly with JDK 17 and Android SDK (`platforms/android-34` + `build-tools/34.0.0`):

**Windows (PowerShell):**

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
```

Optional environment variables: `ANDROID_SDK` (defaults to `D:\Android\SDK`) and `JDK17_BIN`.

**Linux / macOS / Git-Bash:**

```bash
./build.sh
```

> Release builds are signed with a local debug keystore (`debug.keystore`, gitignored). Re-sign with your own release key if distributing publicly.

## Credits & License

- Based on [18wake/OHealthBridge](https://github.com/18wake/OHealthBridge).
- Licensed under the [MIT License](LICENSE).
