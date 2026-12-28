# ToRDP

ToRDP is an Android RDP client built on [FreeRDP](https://github.com/FreeRDP/FreeRDP). It is derived from the vento remote desktop client, narrowed to a single protocol and a single touch model, and is developed independently of upstream vento.

- **Package:** `com.haiyiya.tordp`
- **Protocol:** RDP, through FreeRDP only
- **Touch:** remote touch (RDPEI) only
- **Platform:** Android (API 31+)

## Features

- **Remote touch (RDPEI):** every finger is sent to the remote Windows desktop as a touch contact. Clicks, double clicks, long presses, right-click menus, scrolling, inertia, dragging, marquee selection and multi-finger gestures are all decided by Windows and the application under the finger. The client has no gesture thresholds and no mouse fallback: if the server does not accept touch input, remote touch reports that instead of silently becoming mouse input.
- **FreeRDP integration:** EGFX with hardware-accelerated H.264 video, RemoteFX and bitmap graphics, remote audio (rdpsnd), clipboard, dynamic desktop resize, multi-monitor layout, NLA and legacy TLS options.
- **Android app:** Material Design 3, multi-window support, physical keyboard and mouse, extension keyboard row, mouse overlay, connection records, trust prompts and known hosts.
- **TouchMode extension point:** `TouchMode` and `TouchModes` remain in place so additional interaction modes can be added later.

## Build

Requirements:

- JDK 21
- Android SDK with platform 36, build-tools 36.0.0 and NDK 28.2.13676358
- Rust 1.96 with the `aarch64-linux-android` and `x86_64-linux-android` targets
- `cargo-ndk` 4.1.2
- Meson 1.11.2 (downloaded by Gradle) and Ninja
- Git submodules: `third_party/freerdp` and `third_party/openssl`

```bash
git submodule update --init --recursive
./patch.sh -n
rustup toolchain install
cargo install cargo-ndk@4.1.2
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Unit tests for the platform-independent input stack:

```bash
./gradlew :control:test
```

## Project layout

| Path | Contents |
|------|----------|
| `app/` | Android application: home screen, connection editor, session activity, settings, clipboard, mirroring and drawing |
| `control/` | Platform-independent input stack: `TouchRouter`, `TouchMode`/`TouchModes`, `StrictTouch`, `Contacts`, `Viewport`, `CursorController`, toolbar, mouse overlay, extension keyboard, physical input |
| `backends/api/` | Backend trait, events, options, catalog and the C vtable adapter |
| `backends/runtime/` | Protocol-facing runtime: session thread, callbacks, TLS, video and audio processing |
| `backends/modules/freerdp/` | FreeRDP adapter crate, C shim (`freerdp_session.c`), H.264 and rdpsnd bridges, Android provider |
| `backends/platform/android/` | JNI layer, MediaCodec video decoder, AAudio output, Android Java backend interfaces |
| `backends/ports/freerdp/` | Meson port that builds FreeRDP from `third_party/freerdp` |
| `backends/platform/android/ports/openssl/` | OpenSSL port for Android |
| `patches/freerdp/` | Patches applied to the FreeRDP submodule |
| `docs/` | Project and architecture notes |

## Remote touch (RDPEI)

The strict touch path is:

```
MotionEvent → TouchRouter → TouchModes → StrictTouch → Contacts → TouchChannel
    → Backend.touch() → JNI → FreeRDP shim → RdpeiClientContext.Touch{Begin,Update,End,Cancel}
```

- `StrictTouch` converts screen coordinates to desktop pixels through the same `Viewport` used to draw the picture, claims toolbar/tap-region bands before they reach the channel, and forwards every other finger unchanged.
- `Contacts` tracks contact ids and ordering, enforces the 10-contact limit, freezes contacts while the channel is paused, and cancels them when the channel is lost.
- The FreeRDP shim negotiates `MultiTouchInput`, disables client-side `MultiTouchGestures`, reports channel state (`INITIALIZING`, `READY`, `PAUSED`, `UNAVAILABLE`) with a reason, and calls the RDPEI client interface directly so a missing channel can never fall back to mouse emulation.
- The app shows the channel state in the HUD and as a toast when touch is unavailable, paused or full.

See [docs/project.md](docs/project.md) for the full design.

## Licence and attribution

ToRDP is derived from [vento](https://github.com/pgaskin/vento) by Patrick Gaskin and contributors.

- The application and backend code are licensed under GPL-3.0-or-later; see [LICENSE](LICENSE).
- The `control/` module is licensed under MIT; see [control/LICENSE](control/LICENSE).
- FreeRDP is Apache-2.0; OpenSSL is Apache-2.0. Their licence texts are included in the app's licence screen.
