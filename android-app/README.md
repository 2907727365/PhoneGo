English · [中文](README.zh.md)

# android-app

The APK: a chat interface around the agent in [`../phoneagent`](../phoneagent). The
agent can use the phone's own screen (托管模式) or a virtual display where the
device supports it.

| Piece | Where |
|---|---|
| Chat UI, settings, mode switch, backup | `app/src/main/java/com/phoneagent/app/MainActivity.java` |
| Foreground service that owns the Python runtime | `AgentService.kt` |
| Accessibility bridge: actions and the control tree | `PhoneAgentAccessibilityService.kt` |
| Virtual-display client (talks to the helper) | `AgentService.kt` + `../android-helper` |
| Wireless-debugging pairing | `PairingService.kt`, `pairing/`, `MdnsAdbFinder.kt`, `AdbPortScanner.kt` |
| Export/import of everything a reinstall needs | `Backup.java` |

## Building

The full APK bundles CPython (Chaquopy) and the shell helper. Stage the generated assets before building:

```bash
./sync-python.sh
./sync-helper.sh
./sync-maps.sh
../.toolchain/gradle-8.11.1/bin/gradle --no-daemon assembleDebug
```

A signed release requires `keystore.properties` and its referenced keystore. Gradle
uses `python.path` from `local.properties`, `$BUILD_PYTHON`, or `python3`, in that order.

`build.sh` is a dependency-free UI-shell build only. It does not contain Chaquopy or
the agent runtime and is not the full PhoneGo application.

## Compatibility and operation modes

- Minimum Android version: **Android 10 (API 29)**. The packaged runtime targets
  arm64 (`arm64-v8a`).
- The mode chooser lets you select the phone's own screen or the virtual display.
  Main-screen/托管模式 occupies the screen while the task is running; virtual display
  operation is device/build dependent.
- The current Android app obtains its shell transport through Android wireless
  debugging pairing. Therefore the main-screen option does **not** make ADB optional
  in this version. The ADB-free main-screen backend remains future work.
- Enable PhoneGo's Accessibility service in system settings for reading control
  labels and accessibility actions.
- Enter a model API key in 设置; it is encrypted using Android Keystore.
