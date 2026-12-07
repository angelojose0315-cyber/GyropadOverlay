# Gyropad Overlay — Android starter project

This is a starter Android project (min Android 8+, target SDK 35, compile SDK 36) intended for Android 15/16. It is **not a complete or verified replacement** for the supplied Gyropad userscript.

## Important limitation

The userscript works by overriding `navigator.getGamepads()` inside the GeForce NOW web page and supplying a synthetic standard gamepad. An ordinary companion APK cannot do that inside the official GeForce NOW app. This prototype therefore uses Android's AccessibilityService gesture API to send screen taps/swipes. Those are touchscreen gestures, **not Xbox controller button/axis events**. GeForce NOW games may ignore them, and games that require a real controller may not work. Gyro aiming via repeated touch swipes is experimental and may conflict with game touch handling.

## Build using only an Android phone (GitHub Actions)

1. Extract this ZIP on your phone.
2. In Chrome, open https://github.com and sign in or create an account.
3. Create a **new public or private repository** named `GyropadOverlay` (initialize it empty; do not add a README, license, or .gitignore).
4. Upload the project files and folders from the extracted `GyropadOverlay` folder to the repository root. Include the hidden `.github/workflows/android-build.yml` file. If the mobile website cannot upload folders or hidden files, use GitHub's browser desktop-site mode or the GitHub mobile app's repository upload flow; the workflow file is essential.
5. Open the repository's **Actions** tab. Select **Build Gyropad APK** and tap **Run workflow**. Wait until the run finishes with a green check.
6. Open the completed workflow run, scroll to **Artifacts**, and download `GyropadOverlay-debug-apk`.
7. Open the downloaded artifact ZIP in your phone's Files app, extract it, then tap `app-debug.apk` to install. Android may ask you to allow your browser or Files app to install unknown apps; only enable this for the app you used to download/open the APK, then install.

If GitHub's mobile interface does not allow uploading the folder structure or the hidden workflow file, a computer or a different Android build environment will be needed. Do not upload only the visible app files: the workflow under `.github/workflows/` is required for the cloud build.

## First run

1. Open Gyropad Overlay.
2. Grant **Display over other apps**.
3. Enable **Gyropad Accessibility** in Android Accessibility settings. Android will show a sensitive-permission warning because the service can dispatch gestures. Only enable it if you trust and have reviewed this source.
4. Return to the app and tap Start overlay.
5. Open GeForce NOW and test in a game that supports touchscreen input.

## Current prototype scope

- Draggable floating overlay panel.
- A/B/X/Y, shoulder, menu, stick-click and D-pad overlay buttons.
- Swipe aim pad.
- Gyroscope sensor listener with an on/off toggle.

Not yet implemented: full layout editor, persisted per-control positions/scales, opacity/sensitivity/deadzone UI, proper held-button semantics, reliable touch passthrough, and a true virtual Xbox gamepad. The original script's Gamepad API emulation cannot be ported to a separate APK without changing the host app or using privileged/root-level integration.
