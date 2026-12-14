# Newshadow Host

Android host example for Newshadow, written in Java with native Android views. Create several clones of the same app, then launch, stop and delete each one.

[Project site](https://yg917.github.io/MyVirtualApp/) · [Docs](https://yg917.github.io/MyVirtualApp/docs.html) ([中文](https://yg917.github.io/MyVirtualApp/docs.zh.html)) · [API reference](https://yg917.github.io/MyVirtualApp/docs.html#reference)

## Usage

The app UI is in Chinese. Tap 「添加分身」 (Add clone) and search by app name or package name. The lowest free user ID for that app is filled in by default; you can also enter your own. Tap a clone to launch it; long-press it or tap 「管理」 (Manage) for more actions.

## Build

JDK 21 · Android SDK 37 · Build Tools 36.0.0 · Android 9+ · arm64-v8a

The SDK is distributed separately. Put `newshadow-release.aar` in `app/libs/`, or pass an absolute path with `-PnewshadowAarPath`.

```powershell
./gradlew.bat :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
```

On macOS and Linux use `./gradlew`. The APK is written to `app/build/outputs/apk/release/app-release.apk`.

## Activation

The example is signed with the local Android debug key. The host package name and signing certificate must match the license registration. On first run tap 「卡密激活」 (Activate with license key); a valid existing session is reused automatically.

## Code map

| Entry | Purpose |
| --- | --- |
| [HostApp](app/src/main/java/newshadow/host/HostApp.java) | Initializes the SDK in every process |
| [MainActivity](app/src/main/java/newshadow/host/MainActivity.java) | Clone list, user IDs and actions |
| [AppPicker](app/src/main/java/newshadow/host/AppPicker.java) | Loads and searches installed apps on demand |
| [LicenseActivationController](app/src/main/java/newshadow/host/LicenseActivationController.java) | Online activation and session state |
| [CloneManagementQueue](app/src/main/java/newshadow/host/CloneManagementQueue.java) | Runs clone operations serially |
| [LaunchFeedback](app/src/main/java/newshadow/host/LaunchFeedback.java) | Tells apart submitted, queued and rejected launches |

[Debugging and API changes](app/README.md) · [Unit tests](app/src/test/java/newshadow/host)
