<p align="center">
  <img src="assets/banner.png" alt="ShieldAFR Banner" width="760" />
</p>

<h1 align="center">ShieldAFR</h1>

<p align="center">
  Self-contained Auto Frame Rate (AFR) app for <strong>NVIDIA Shield TV</strong> (Android 11 / <code>mdarcy</code>)<br/>
  <strong>No root · No AccessibilityService · No external Shizuku</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-1.1.0-76B900?style=flat-square&labelColor=0D0F0E" alt="Version 1.1.0" />
  <img src="https://img.shields.io/badge/platform-Android%20TV%2011%20(API%2030)-F2F5EE?style=flat-square&labelColor=0D0F0E" alt="Android TV 11" />
  <img src="https://img.shields.io/badge/license-GPLv3-76B900?style=flat-square&labelColor=0D0F0E" alt="GPLv3 License" />
</p>

---

## Overview

**ShieldAFR** (`com.shield.afr`) is a lightweight, single-APK Kotlin Android TV app that automatically matches your TV's HDMI refresh rate to the real frame rate of the video being played — built specifically for **NVIDIA Shield TV (2019 Pro, `mdarcy`, Android 11 / API 30)**.

Unlike older refresh-rate switchers, ShieldAFR does **not** use `AccessibilityService`, root access, or external helper apps like Shizuku. Instead, it embeds a minimal pure-Kotlin local ADB client (`127.0.0.1:5555`) with zero BouncyCastle or desktop dependencies.

<p align="center">
  <img src="assets/icon.png" alt="ShieldAFR Icon" width="112" />
</p>

---

## Key Features

- **Built-in Local ADB Client (`127.0.0.1:5555`)**
  - Pure-Kotlin ADB protocol implementation (`CNXN`, `AUTH`, `OPEN`, `OKAY`, `WRTE`, `CLSE`) using Android's standard `java.security` APIs (no BouncyCastle, no `java.awt.*`, no R8 issues).
  - Generates and persists an RSA-2048 keypair (`mincrypt` public key format) in `filesDir/adb/`, so you only approve **"Always allow"** once on your TV.
  - Self-grants `SYSTEM_ALERT_WINDOW` and adds itself to `deviceidle whitelist` automatically upon connecting.
  - Exponential backoff reconnect and automatic startup on `BOOT_COMPLETED`.

- **Dynamic HDMI Mode Discovery (`dumpsys display`)**
  - Never hardcodes `modeId`. Dynamically maps `(current resolution, target fps) → modeId` (keeping `3840×2160` across switches on 4K displays).

- **Accurate FPS Detection (No `logcat`)**
  - **Primary method:** `dumpsys SurfaceFlinger --latency "<layer>"` using `actualPresentTime` (column 2), filtering `0` / `Long.MAX_VALUE`, discarding seek/buffering jumps (`Δt > 200 ms`), and computing `fps = vsyncHz / mean(k)`.
  - **Automatic fallback:** `dumpsys SurfaceFlinger --timestats` (`-clear -enable`, 3 s window, `-dump`) when `--latency` returns no valid frames (e.g., tunneled / HDR playback).
  - **Family-based classification** (not nearest-mode distance):
    - `[23.0 .. 24.45]` → **24** (default `23.976` / configurable `24.0` / skip)
    - `(24.45 .. 25.6]` → **25** (default `25.0` / configurable `50.0` / skip)
    - `[28.8 .. 30.8]` → **30** (default `29.97` / configurable `30.0` / skip)
    - `[48.5 .. 51.5]` → **50** (`50.0`)
    - `[58.0 .. 62.0]` → **60** (default `59.94` / configurable `60.0` / skip)

- **Overlay Mode Switching + Session Hysteresis**
  - Uses an invisible `1×1` `TYPE_APPLICATION_OVERLAY` window (`alpha = 0f`) with `preferredDisplayModeId`.
  - Locks the selected HDMI mode for the duration of a playback session (survives pauses and seeks) and restores the base mode after a configurable exit delay (default `3 s`).
  - Preconfigured **enabled** for `Disney+`, `Prime Video`, `YouTube (Android TV)`, `Max`, `Apple TV`, and `Netflix`; **excluded by default** for apps with native AFR (`Kodi`, `Plex`, `Vimu`, `SmartTube`, `TiviMate`).
  - Shows **only installed apps** in the Apps list (using Android 11 `<queries>` instead of `QUERY_ALL_PACKAGES`), preserves all presets for future installs, and includes a **`+ Add app`** picker with discreet native-AFR warnings.

- **Per-App Switch Strategies (Including DRM Workarounds)**
  - **Auto direct:** switches HDMI refresh rate immediately during playback.
  - **Pause & switch:** `MEDIA_PAUSE` → HDMI switch → configurable handshake wait (`1.5–6.0 s`, default `2.5 s`) → `MEDIA_PLAY`.
  - **Reopen (DRM):** `BACK` (closes player outside DRM, guarded against exiting `PlaybackActivity` or episode transitions) → HDMI switch → configurable handshake wait → `DPAD_CENTER`.
  - **Fixed on open:** switches immediately when opening an app (selectable Hz: `23.976`, `24`, `25`, `29.97`, `30`, `50`, `59.94`, `60`).
  - **Combined (`Fixed + Reopen`):** preconfigured for **Disney+** (`23.976 Hz` on open + `Reopen` if a specific title plays at a different frame rate such as `25`, `29.97`, or `50` fps).

- **OLED-Friendly Floating FPS & TV Hz OSD Banner**
  - Minimal non-focusable pill showing the video's measured FPS, the TV's real output resolution from `dumpsys display` (e.g., `4K` / `1080p`), and the live HDMI refresh rate (e.g., `Video 23.895 fps · TV 4K · 59.940 → 23.976 Hz · latency`).
  - Configurable **auto-hide** (`Always`, `5 s`, `10 s`, `15 s` — re-shows briefly when FPS or HDMI mode changes), **position** (`Bottom` / `Top`), and **style** (`Compact` / `Detailed`).
  - Displays a **green checkmark (`✓`)** badge and subtle green border when the video FPS matches the TV's refresh rate, or a **red cross (`✕`)** badge and subtle red border when they do not match (using `FpsDetector.isFpsMatchingTv`).
  - Also works when AFR, an app, or a single-mode Smart TV has switching disabled (read-only informational mode) as long as the `OSD` toggle is on.

- **Two-Tier Leanback TV UI (English & Spanish)**
  - **Simple mode** (default): uncluttered dashboard with `CURRENT VIDEO`, `YOUR TV NOW`, `AFR Active/Paused`, `OSD: ON/OFF`, compact OSD chips, `Apps`, and single-button per-app behavior presets.
  - **Expert mode**: full telemetry (`ADB`, `Overlay`, `latency`/`timestats`, `modeId`, session lock), passive fine 24p diagnostic (`23.976` pure `2-3-2-3` vs `24.000` with `2-2` doublet every ~400 frames — no extra black-screen switch), `Test 23.976 Hz (5 s)`, timing steppers (`Before`, `Handshake`, `On exit`), granular `24/25/30/60` family selectors, and the last 30 internal events (`ShieldAFR`).
  - Automatic language selection: follows the Shield's system language for **Spanish**, defaults/falls back to **English**, with a quick **`Auto` / `EN` / `ES`** toggle in the header.
  - Detects and warns if legacy `mobi.bytearray.refreshrate` AccessibilityService is still active.

---

## First-Run Setup (NVIDIA Shield TV)

1. Download the latest APK from [GitHub Releases](https://github.com/Johanst21/ShieldAFR/releases).
2. Enable **Developer Options** on your Shield (`Settings → Device Preferences → About → Build` × 7).
3. Enable **Network debugging** (ADB over TCP port `5555`).
4. Install and open **ShieldAFR**.
5. When the **Allow USB debugging?** prompt appears, check **Always allow from this computer** and tap **OK**.
6. The status indicator turns green (**Ready** / **Connected**) and `SYSTEM_ALERT_WINDOW` + battery exemption are granted automatically.

> **Security note:** ShieldAFR connects strictly to loopback (`127.0.0.1:5555`) using a device-local RSA-2048 keypair generated inside the app's private storage (`filesDir/adb/`). No traffic or keys ever leave your device. Keep Network debugging restricted to your trusted home LAN.

> **Note on Disney+:** On `mdarcy` (Android 11), Disney+ drops `PlaybackActivity` when HDMI renegotiates during an active Widevine L1 session (even when paused). That is why ShieldAFR preconfigures Disney+ with **`Fixed 23.976 Hz + Reopen`**.

---

## Tested Apps & Default Presets

| App | Package | Default State | Strategy / Preset |
| --- | --- | --- | --- |
| **Disney+** | `com.disney.disneyplus` | ON | `Fixed 23.976 Hz + Reopen` |
| **Prime Video** | `com.amazon.amazonvideo.livingroom` | ON | `Auto direct` |
| **YouTube (Android TV)** | `com.google.android.youtube.tv` | ON | `Auto direct` |
| **Max** | `com.wbd.stream` | ON | `Auto direct` |
| **Apple TV** | `com.apple.atve.androidtv.appletv` | ON | `Auto direct` |
| **Netflix** | `com.netflix.ninja` | ON | `Auto direct` |
| **Kodi / Plex / Vimu / SmartTube / TiviMate** | *(native AFR apps)* | OFF (excluded) | Manual opt-in (native AFR warning) |

---

## Compatibility Notes

| Device / OS | Status | Notes |
| --- | --- | --- |
| **NVIDIA Shield TV 2019 Pro (Android 11 / `mdarcy`)** | **Fully tested** | Target device. Local ADB `:5555`, overlay switching, `--latency`, and `--timestats` verified on hardware. |
| **Other NVIDIA Shield TVs (2015 / 2017 / 2019 Tube, Android 11)** | Likely compatible | Same Android TV 11 software stack and Shield display modes; untested on those specific SKUs. |
| **Single-mode integrated Smart TVs (e.g., Xiaomi `MiTV-MOOQ0`, TCL P635)** | Informational OSD only | These TVs often expose only 1 display mode (`60 Hz`) in `dumpsys display`. ShieldAFR detects this automatically, warns the user, locks the AFR toggle, and keeps the informational FPS OSD working. |
| **Xiaomi Mi Box S (3rd Gen, Android 14)** | Partial / untested | Installable (`minSdk 30`), but Android 14 may use random-port wireless debugging, stricter overlay mode voting, and updated `dumpsys display` syntax (`vsyncRate`). |
| **Xiaomi Mi Box 1 (Android 9)** | Requires `minSdk 28` | Current build targets `minSdk = 30`. Lowering to API 28 makes the app installable, though Amlogic Android 9 builds may lack persistent `:5555` ADB and `--timestats`. |

---

## Build from Source

Requirements: **JDK 21** (or 17+), **Android SDK 34**, and **Gradle 9.4.1** (AGP 9.2.0).

```bash
# Configure sdk.dir in local.properties
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

# Run JVM unit tests (includes real mdarcy dumpsys fixtures)
gradle testDebugUnitTest

# Build debug APK
gradle assembleDebug

# Install via ADB
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Project Status

- **Current version:** `1.1.0` (`versionCode = 2`).
- Downloads available on [GitHub Releases](https://github.com/Johanst21/ShieldAFR/releases).

---

## License

This project is licensed under the **GNU General Public License v3.0 (GPLv3)** — see the [LICENSE](LICENSE) file for details.
