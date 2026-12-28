# ToRDP project notes

ToRDP is a standalone Android RDP client derived from the vento codebase. It keeps the Android app, the FreeRDP integration and the audio/video pipeline, and removes every other protocol and touch mode. Upstream vento is no longer tracked.

## Scope

| Area | Decision |
|------|----------|
| Protocol | FreeRDP only. IronRDP, RFB, LibVNC, TigerVNC, RealVNC, SPICE and RustDesk modules, ports, patches, submodules and scripts are removed. |
| Platform | Android only. The Linux client, its platform crate, FFmpeg/dav1d/libva/winit submodules and Linux CI jobs are removed. |
| Touch | Remote touch (RDPEI) only. The touchpad gesture recognizer and direct-touch mode are removed. `TouchMode` and `TouchModes` remain as the extension point for future modes. |
| Identity | App name `ToRDP`, application id `com.haiyiya.tordp`, Gradle root project `tordp`. Internal Java packages remain `net.pgaskin.remotedesktop.*` for now so JNI class names and generated code stay stable. |
| Upstream | No upstream remote tracking. The repository is developed as ToRDP. |

## Repository layout

- `app/` — Android application.
- `control/` — pure-Java input stack and UI widgets (unit-tested on the JVM).
- `backends/api/` — `Backend` trait, events, options, catalog, C vtable adapter.
- `backends/runtime/` — protocol runtime, TLS, media decode/convert/audio queue.
- `backends/modules/freerdp/` — FreeRDP adapter crate, C shim, H.264 and rdpsnd bridges, Android provider.
- `backends/platform/android/` — JNI layer, MediaCodec, AAudio, Java backend interfaces.
- `backends/ports/freerdp/` — Meson build of FreeRDP from `third_party/freerdp`.
- `backends/platform/android/ports/openssl/` — OpenSSL for Android.
- `patches/freerdp/` — patches applied to the FreeRDP submodule by `patch.sh`.

## Touch mode architecture

`TouchMode` currently has one value, `TOUCH`. `TouchModes` is the single `TouchRouter.Listener` the router is built on; it dispatches to the active mode and is the place to add future modes. `StrictTouch` is the RDPEI mode:

- **No client-side gestures.** There are no thresholds or timers in `StrictTouch` or `Contacts`. A finger down/move/up becomes `DOWN`/`MOTION`/`UP`; a cancelled stream becomes `CANCEL`.
- **Coordinates.** Screen points are converted through `Viewport` at the event edge and floored once. The FreeRDP shim clamps them into the desktop.
- **Bands.** Toolbar/tap-region bands are claimed in `TouchRouter` before the channel sees them, so a band tap never becomes a contact.
- **Channel states.** `Contacts` has four states: `UNAVAILABLE`, `INITIALIZING`, `READY`, `PAUSED`. Contacts are only sent in `READY`. A pause freezes contacts and flushes owed closes on resume; a lost channel cancels contacts and forgets them.
- **Capacity.** At most 10 contacts (`FREERDP_MAX_TOUCH_CONTACTS`). A finger beyond the limit is dropped and reported as `OVERFULL`.
- **No mouse fallback.** `StrictTouch.Desktop` has no button, wheel or cursor method. The FreeRDP shim calls `RdpeiClientContext.TouchBegin/TouchUpdate/TouchEnd/TouchCancel` directly instead of `freerdp_client_handle_touch`, which would emulate a mouse when RDPEI is absent.

### Backend contract

`backends/api/include/vento/backend.h` adds optional session operations:

- `touch(session, flags, finger, x, y) → VENTO_TOUCH_OK | NO | FULL | ERROR`
- `touch_state(session) → VENTO_TOUCH_UNAVAILABLE | INITIALIZING | READY | PAUSED`

and a `touch_state(user, state, why)` callback with reasons `NONE`, `NOT_OFFERED`, `CLOSED`, `SEND`, `VIEW_ONLY`, `SUSPENDED`.

The FreeRDP shim reports `UNAVAILABLE/NOT_OFFERED` if the channel has not opened within 3 seconds of connecting, `UNAVAILABLE/CLOSED` when it closes, and `PAUSED` for server suspend or a view-only session.

## FreeRDP integration

- `backends/modules/freerdp/cpp/freerdp_session.c` is the shim over FreeRDP's client. It negotiates `MultiTouchInput`, turns off `MultiTouchGestures`, adopts the RDPEI client context, installs suspend/resume handlers, and drives the touch channel.
- `h264_vento.c` hands H.264 surfaces to the platform decoder through `vento/video.h`.
- `rdpsnd_vento.c` plays remote audio through `vento/audio.h`.
- `backends/modules/freerdp/catalog.rs` defines the connection options: NLA, legacy TLS, desktop size, orientation, display scale, monitors, graphics mode, visual effects, sound, compression and view-only.
- `backends/platform/android/` supplies MediaCodec video decoding and AAudio output.

## Build and CI

- Gradle modules: `:app`, `:control`, `:backends`, `:backends:freerdp`.
- Cargo workspace members: `backends/runtime`, `backends/api`, `backends/platform/android`, `backends/platform/android/codegen`, `backends/modules/freerdp`.
- Submodules: `third_party/freerdp`, `third_party/openssl`.
- CI (`.github/workflows/ci.yml`) runs Rust checks/tests/clippy, control unit tests, and an Android debug build.
- Native code is built by Meson from the pinned FreeRDP and OpenSSL trees; `patch.sh -n` applies `patches/freerdp`.

## Known limitations

- Only the FreeRDP backend exists; a connection record naming another backend is shown as unsupported.
- Remote touch requires the server to accept RDPEI (touch redirection). Servers or gateways that do not offer it report `UNAVAILABLE/NOT_OFFERED`; there is no fallback mode.
- The internal Java namespace is still `net.pgaskin.remotedesktop`; only the application id and app name changed in this pass.
- The playground and gesture-fixture tests were removed with the touchpad/direct modes; new interaction tests should be added alongside future `TouchMode` values.
