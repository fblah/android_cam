# android_cam — Vivo X200 Pro High-Frame-Rate Open Camera Fork

A customized fork of [Open Camera](https://opencamera.org.uk/) (`net.sourceforge.opencamera`) engineered to probe, unlock, and record **real-time 1x high-frame-rate video** (**1080p @ 240 fps** and **4K @ 120 fps** with synced 1x audio and HEVC high-bitrate encoding) on the **Vivo X200 Pro** (MediaTek Dimensity 9400, Android 15/16) without breaking existing RAW/DNG photo capture, manual ISO/focus, or standard 30/60 fps video recording.

## Key Features

1. **X200 Pro HAL Capability Probe (`Settings -> Video settings -> X200 Pro HAL Probe`)**
   - Enumerates every logical and physical Camera2 ID (`getPhysicalCameraIds()`).
   - Queries `SCALER_STREAM_CONFIGURATION_MAP` (`getHighSpeedVideoSizes()`, `getHighSpeedVideoFpsRangesFor()`, `getOutputSizes(MediaRecorder.class)`), `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES`, `CamcorderProfile.hasProfile(...)`, and Vivo/MediaTek vendor keys (`vivo`, `mediatek`, `mtk`, `highspeed`, `fps`, `smvr`).
   - Includes a one-tap **Copy JSON Report** button to share exact on-device HAL data.
2. **True High-Speed Capture Pipeline (`HighSpeedSessionManager`)**
   - Routes 120/240 fps capture through `SessionConfiguration.SESSION_HIGH_SPEED` / `CameraDevice.createConstrainedHighSpeedCaptureSession()` with `TEMPLATE_RECORD`, `[targetFps, targetFps]` AE lock, conflicting EIS/HDR sanitization (`CONTROL_VIDEO_STABILIZATION_MODE_OFF`, preserving hardware OIS), and `createHighSpeedRequestList()` + `setRepeatingBurst()`.
   - Includes a **High-Speed Capture Session Mode** toggle in Video Settings to switch to a **Standard High-FPS Session** fallback if Dimensity 9400 exposes 120/240 fps in standard AE ranges.
3. **Real-Time 1x Encoding (No Slow-Mo Time-Stretching)**
   - Explicitly sets both `MediaRecorder.setVideoFrameRate(targetFps)` and `MediaRecorder.setCaptureRate((double) targetFps)` so MP4 timestamps advance at real-time 1x speed.
   - Keeps audio recording enabled and synced at 1x speed.
   - Defaults high-FPS capture to **HEVC (`VideoEncoder.HEVC`)** with selectable **80 / 120 / 160 Mbps** presets (default 120 Mbps).
4. **Viewfinder HUD Quick Controls (Video Mode)**
   - **Resolution (`1080p` / `4K`)** and **FPS (`30` / `60` / `120` / `240`)** pills with real-time HAL compatibility validation (invalid combinations greyed out).
   - **Shutter Speed Lock** (`Auto` / `1/240s` / `1/480s` / `1/1000s`) and **Anti-Banding** (`Auto` / `50Hz` / `60Hz`) toggles right beside the FPS pill.
   - **Lens Switcher** across back sensors (Ultra-wide, Main 1x, Telephoto 3.7x) with per-lens `120`/`240` support badges.
5. **Consistent Release Signing & In-App GitHub Auto-Updater**
   - Uses a consistent dev signing keystore (`app/dev-release.p12`) by default (overridable via `KEYSTORE_BASE64` GitHub Secrets) so every release APK supports **in-place updates** without uninstalling.
   - Automatically checks GitHub Releases on launch (throttled to every 6 hours) and manually via **Settings -> Video settings -> Check for Updates**.

## Building Locally

Requires **JDK 17** and **Android SDK (API 36)**:

```bash
./gradlew assembleDebug
./gradlew assembleRelease
```

APKs are written to:
- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

## Installing from GitHub Releases

1. Open the [Releases](https://github.com/fblah/android_cam/releases) tab.
2. Download `android_cam-vX.Y.Z-release.apk` on your Vivo X200 Pro and install.
3. Subsequent releases can be installed directly in place via the in-app update prompt or from **Settings -> Video settings -> Check for Updates**.

## Running the X200 Pro HAL Probe

1. Launch the app and grant Camera & Microphone permissions.
2. Open **Settings -> Video settings -> X200 Pro HAL Probe**.
3. Tap **Copy JSON Report** to copy the full logical/physical camera & vendor key report to your clipboard.

## Publishing a New Release

Push a semantic version tag starting with `v` to trigger `.github/workflows/release.yml`:

```bash
git tag v0.1.0
git push origin v0.1.0
```

You can also trigger a release manually from the **Actions -> Automated GitHub APK Release -> Run workflow** button.

## Optional Custom Release Keystore Secrets

By default, CI signs releases with `app/dev-release.p12` so all builds share the same signature. If you prefer a private keystore in GitHub Secrets, configure:
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`
