# multica-android

An open-source Android client for controlling a self-hosted [Multica](https://github.com/multica-ai/multica) instance from your phone — designed for a landscape, game-like desktop experience with true proportional scaling, optional portrait mode, and **Smart Auto** connectivity (direct LAN/VPN preferred with automatic HTTPS/WSS relay fallback).

## Key Features

- **Landscape-first desktop feel**: Defaults to dual-direction landscape (`sensorLandscape`) with immersive fullscreen and display-cutout safe-area handling.
- **Configurable orientation**: Switch between **Landscape (default)**, **Portrait**, and **Follow System** in settings.
- **True proportional scaling**: Uses Chromium layout-viewport scaling so Multica's full desktop layout (sidebar, boards, chat, terminals, plugins) scales crisply without breaking fixed elements, popovers, or touch hit targets. Landscape and portrait remember their scale independently.
- **Game-style floating assistant**: A draggable, edge-snapping translucent bubble (auto-fades when idle) for quick access to scaling, orientation toggle, refresh, navigation, server switching, keep-screen-on, and settings.
- **Smart Auto connectivity**:
  - **Direct first**: Low-latency direct connection over LAN, VPN, Tailscale, or `adb reverse`.
  - **HTTPS/WSS Relay fallback**: Lightweight self-hostable `bridge` + `relay` (`tunnel/`) using outbound HTTPS/WSS (port 443) to traverse mobile carrier NAT and firewalls, with QR-code pairing (`multica://connect?...`).
  - **Zero hardcoded addresses**: No built-in servers or personal defaults — add your own server manually or scan a pairing QR code.

## Repository Layout

```text
android/   # Kotlin + Jetpack Compose + Material 3 Android app (coming in PR #1)
tunnel/    # Go HTTPS/WSS bridge & relay server with QR pairing (coming in PR #2)
```

## Contributing

Development is tracked via GitHub Issues and Pull Requests. Please ensure no private hostnames, IP addresses, credentials, or personal details are committed.

## License

[MIT](LICENSE)
