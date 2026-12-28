# tvlimit

Daily watching-time limits per app for Android TV, Fire TV and similar devices (Android 6+).
When an app reaches its limit, a lock screen covers it until the 4-character passcode is typed on a 3 x 4 pad:

    1 2 3
    4 5 6
    7 8 9
    A 0 B

## Screenshots

| Time is up | Extra time |
|---|---|
| ![Lock screen over an app that reached its limit](docs/screenshots/lock.png) | ![Choice of extra time after the right code](docs/screenshots/grant.png) |

| Limits per app | Permissions |
|---|---|
| ![List of apps with their limits and blocked hours](docs/screenshots/apps.png) | ![Permissions screen](docs/screenshots/permissions.png) |

| First start |
|---|
| <img src="docs/screenshots/choose.png" alt="Choosing a passcode" width="50%"> |

Taken on an Android TV 9 emulator with example limits.

## Download

Get `tvlimit-1.0.0.apk` from the [latest release](https://github.com/ahallais/tvlimit/releases/latest), then:

    adb connect <TV_IP>:5555
    adb -s <TV_IP>:5555 install -r tvlimit-1.0.0.apk

## Requirements

- JDK 17 or later
- Android SDK with platform 37; set its path in `local.properties` (`sdk.dir=/path/to/Sdk`) or `ANDROID_HOME`
- A TV with ADB debugging turned on, to install the app

## Build and install

    export JAVA_HOME=~/Android/jdk
    ./gradlew assembleDebug
    adb connect <TV_IP>:5555
    adb -s <TV_IP>:5555 install -r app/build/outputs/apk/debug/app-debug.apk

Icons are generated from `TVOK.jpg` by `tools/make_icons.py`.

Tests: `./gradlew testDebugUnitTest` (add `-Pscreens=/some/dir` to save pictures of the lock screen).

## Use

1. Open tvlimit and choose a passcode.
2. Grant the two permissions (below).
3. Select an app and set its daily limit (or "Always ask for the code") and its blocked hours, e.g. 21:00 – 07:00.
   Both are separate for each app and can be combined.

After the right code, choose +15, +30, +60 minutes or the rest of the day (during blocked hours: until they end).
Extra daily time does not carry over into blocked hours. Usage restarts at midnight.
Blocked hours follow the TV's clock, so lock Settings if someone might change it.
After 5 wrong codes there is a wait of 30 s, doubling with each further mistake.
The pad works with the D-pad, the remote's number keys, touch or a keyboard. Back erases, then leaves the app.

## Permissions

The app needs usage access (which app is open) and display over other apps (the lock). Three ways to grant them:

- **Grant automatically**: the app connects to the TV's own ADB service on `127.0.0.1:5555` and runs the commands below.
  Turn on USB / ADB / network debugging in the developer options first, then accept the TV's "Allow debugging?" request.
- **Settings buttons**, on TVs that have these settings screens.
- **From a PC** (the app shows these with the right user id):

      adb shell appops set --user 0 fr.hallais.tvlimit GET_USAGE_STATS allow
      adb shell appops set --user 0 fr.hallais.tvlimit SYSTEM_ALERT_WINDOW allow

  With several devices connected, name the TV, e.g. for a Fire TV Cube:

      adb connect <TV_IP>:5555
      adb -s <TV_IP>:5555 shell appops set --user 0 fr.hallais.tvlimit GET_USAGE_STATS allow
      adb -s <TV_IP>:5555 shell appops set --user 0 fr.hallais.tvlimit SYSTEM_ALERT_WINDOW allow

  To check them (each should answer `allow`):

      adb -s <TV_IP>:5555 shell appops get fr.hallais.tvlimit GET_USAGE_STATS
      adb -s <TV_IP>:5555 shell appops get fr.hallais.tvlimit SYSTEM_ALERT_WINDOW

  To undo them, run the `set` commands with `default` instead of `allow`. Limits then stop working.

The automatic way does not work with "Wireless debugging" of Android 11+, which needs pairing and encryption.

## Limits to know about

- Someone can get around the app by stopping or uninstalling it. Set Settings to "Always ask for the code" to make that
  harder. Some launchers can also uninstall apps directly.
- Usage is counted only while tvlimit is running and has its permissions, so time before setup is not included.
- Video in picture-in-picture and background sound are not counted.

## Code

| File | Role |
|---|---|
| `Store.kt` | Passcode, limits, today's usage, extra time |
| `Foreground.kt` | Which app is on screen |
| `MonitorService.kt` | Counts time, shows and removes the lock |
| `LockOverlay.kt`, `PasscodeView.kt` | Lock screen and pad |
| `SelfAdb.kt`, `Permissions.kt` | ADB client and permission commands |
| `MainActivity.kt`, `Apps.kt` | Settings screens |

## License

Public domain, under the [Unlicense](LICENSE): do what you want with it.
