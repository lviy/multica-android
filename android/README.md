# multica-android (`android/`)

Kotlin + Jetpack Compose + Material 3 Android client for controlling a self-hosted Multica instance from a phone.

## Features

- **Landscape-first immersive UI**: Defaults to dual-direction `sensorLandscape` with translucent immersive fullscreen and display-cutout safe-area padding. Switchable to Portrait or Follow System in Settings.
- **True proportional scaling (`ViewportScaleEngine`)**: Dynamically injects Chromium layout viewport logical width (default `1280px` in landscape, `960px` in portrait, presets + `640px`–`1920px` continuous slider, saved independently per orientation) with a `MutationObserver` guard and `resize` dispatch.
- **Smart Auto connectivity**: Probes Direct URL (LAN / VPN / Tailscale / `adb reverse`) first with a short timeout and transparently falls back to HTTPS Relay (`/_multica_relay/auth` HttpOnly cookie bootstrap). Pluggable `ConnectionTransport` interface reserves room for future P2P transports.
- **Zero hardcoded servers**: Add servers manually or scan a `multica://connect?...` QR code printed by `multica-bridge`.
- **Game-style floating assistant**: Draggable, edge-snapping, auto-fading bubble (or optional edge handle) for quick scale, orientation, navigation, keep-screen-on, server switching, and settings.

## Local Build & Test

Requires **JDK 17** and **Android SDK 35** (`platforms;android-35`, `build-tools;35.0.0`).

```bash
cd android
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The debug APK is generated at `android/app/build/outputs/apk/debug/app-debug.apk`.

## USB Local Connection Tip

When connected over USB with ADB debugging enabled:

```bash
adb reverse tcp:3000 tcp:3000
```

Then add `http://localhost:3000` as the Direct URL in the app.
