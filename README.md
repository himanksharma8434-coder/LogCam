# logcam

A native Android video camera app (Kotlin, Jetpack Compose, Camera2, MediaCodec, MediaMuxer) built to capture flat, **log-style 8-bit HEVC footage** with manual camera controls for mobile color grading.

> **Scope note:** This app captures an **8-bit log-style profile** tagged as **BT.709 SDR** (`tonemap` contrast curve over Camera2 output), **not** 10-bit, HDR, or true hardware RAW log.

---

## What this project helps with

Default smartphone camera apps apply aggressive contrast, sharpening, temporal noise reduction, and saturated Rec.709 tone curves directly in-camera. Once baked into an 8-bit MP4, shadows crush quickly, highlights clip harshly, and heavy color grades break down.

**logcam** helps solve this on standard Android Camera2 devices by:

1. **Flattening the picture before compression** — replaces the phone's high-contrast tone curve with a parametric logarithmic transfer curve (`LogCurve`) so shadows and midtones retain smoother tonal separation for grading.
2. **Turning off in-camera baked processing where supported** — disables Camera2 edge enhancement (`EDGE_MODE_OFF`), noise reduction (`NOISE_REDUCTION_MODE_OFF`), and electronic video stabilization (`CONTROL_VIDEO_STABILIZATION_MODE_OFF`) when the hardware exposes them.
3. **Keeping exposure, focus, and framing consistent** — provides true manual ISO/shutter, manual focus pulls, and smooth zoom (`1x–6x`) that work live in preview and while recording, preventing mid-take brightness jumps or focus hunting.
4. **Discovering hardware capabilities honestly** — queries `CameraCharacteristics`, `StreamConfigurationMap`, and `MediaCodecList` at runtime instead of hardcoding device limits, hiding unsupported profiles or resolutions cleanly.

---

## Before Log, After Log & Color Grade Potential

| Before Log (Stock Rec.709 Look) | After Log (LogCam Flat Capture) | Color Grade Potential |
| :---: | :---: | :---: |
| ![Before Log — Stock Rec.709 Look](docs/images/before_log.jpg) | ![After Log — LogCam Flat Capture](docs/images/after_log.jpg) | ![Color Grade Potential — Graded Output](docs/images/color_graded.jpg) |
| **Baked contrast & sharpening** (`s = 0.0`): harsh edge crunch, oversaturated wall tones, crushed blacks inside the archway vault, and hard-clipped sky/cloud highlights. | **Flat log-style capture** (`LogCurve`, edge/NR off): lifts shadow detail in dark stone masonry and clothing while softly rolling off bright clouds and sunlit facades with neutral chroma. | **Flexible grading latitude**: preserves texture in deep shadows and bright sky while allowing filmic contrast, cool slate-teal shadows, and warm golden highlights without ringing or banding artifacts. |

> *Visual illustration generated from a single linear scene using LogCam's `LogCurve` transfer function (`s = 0.0` vs. `s = 0.70`, unsharpened) and a post-grade cinema S-curve + split-tone look.*

---

## How it works

### 1. Log-style tone curve (`LogCurve`)
Both preview rendering and encoded video frames pass through Camera2's `TONEMAP_MODE_CONTRAST_CURVE` (`TonemapCurve`), using the same curve across R, G, and B channels (`LogCurve.kt`):

For linear input $x \in [0, 1]$ and adjustable strength $s \in [0, 1]$ (default `0.5`):

$$\mathrm{srgb}(x) = \begin{cases} 12.92 x & x \le 0.0031308 \\ 1.055 x^{1/2.4} - 0.055 & x > 0.0031308 \end{cases}$$

$$\mathrm{log}(x) = \frac{\ln(1 + 6x)}{\ln(7)}$$

$$y(x) = (1 - s)\,\mathrm{srgb}(x) + s\,\mathrm{log}(x)$$

- Points are sampled non-linearly ($x = t^2$) so tonal precision is denser in the shadows near black, up to `min(64, TONEMAP_MAX_CURVE_POINTS)`.
- Strength (`0%–100%`) can be toggled or adjusted live before recording and is **locked while recording** so tone response stays uniform across a clip.

![LogCurve Transfer Function](docs/images/logcurve_transfer.png)

### 2. Camera2 control & smooth zoom pipeline (`Camera2Engine`)
All Camera2 device open/close operations, capture session creation, and repeating capture requests run off the main thread on `LogCamCameraThread` (`HandlerThread`):

- **Preview orientation (`CameraPreviewSurface`)**: computes `TextureView` transform matrices (`90° → -90°`, `270° → +90°`, `180° → 180°`) synced to live `DisplayManager` updates so landscape preview never stretches or flips upside down.
- **Exposure (`EXP`)**: switches cleanly between `AUTO` and `MANUAL` ISO + shutter speed; switching from `AUTO` to `MANUAL` seeds both ISO and exposure time from the last metered `TotalCaptureResult` so exposure does not jump.
- **Focus (`FOC`)**: supports `AUTO` continuous video AF (with zoom-aware tap-to-focus via `MeteringGeometry` and `ZoomHelper.computeEffectiveAfBounds`) and `MANUAL` (`FAR (∞)` to `CLOSE` via `LENS_FOCUS_DISTANCE`), including live focus pulling while recording.
- **Zoom (`1X`, `2X`, `1x–6x`, pinch-to-zoom)**:
  - Quick presets (`1X`, `2X`, and `3X`/`4X`/`6X` in the `ZOM` dial) run a `300 ms` geometric cubic ease-in-out animation (`ZoomHelper.interpolateZoomRatio`) updated at ~60 Hz (`16 ms`) on `CONTROL_ZOOM_RATIO` (falling back to `SCALER_CROP_REGION` on older APIs).
  - Manual slider dragging uses logarithmic travel (`1x`–`6x`, clamped to the device's `CONTROL_ZOOM_RATIO_RANGE`) paired with 60 Hz geometric chase smoothing (`ZoomHelper.chaseZoomRatio`) and two-finger pinch-to-zoom on the preview.
  - `CameraCapabilitiesInspector` scans for accessible non-`SYSTEM_CAMERA` optical telephoto / `LOGICAL_MULTI_CAMERA` sensors; on devices that mark auxiliary lenses as `SYSTEM_CAMERA` (such as CMF Phone 2 Pro on stock Nothing OS), zoom cleanly uses the main back sensor (`DIG` badge) within Android's third-party camera permissions.

### 3. Synchronized HEVC + AAC recording (`VideoRecordingPipeline`)
When recording starts, `Camera2Engine` attaches a hardware `MediaCodec` input `Surface` directly to the Camera2 capture session so frames encode zero-copy off the GPU/ISP pipeline:

- **Video encoding**: hardware `HEVC` (`HEVCProfileMain` 8-bit, `VBR`, `KEY_MAX_B_FRAMES = 0` with fallback when unsupported, tagged `COLOR_STANDARD_BT709`, `COLOR_TRANSFER_SDR_VIDEO`, `COLOR_RANGE_LIMITED`). Target bitrates scale by profile and clamp to codec limits (`4K30` ~90 Mbps, `1080p30` ~45 Mbps, `1080p60` ~65 Mbps where supported).
- **Audio capture & sync (`RecordingMath`)**: captures 48 kHz PCM via `AudioRecord` and encodes 48 kHz `AAC-LC` (`192 kbps` target clamped to encoder limits) on dedicated `LogCamVideoMuxThread` and `LogCamAudioThread`. Presentation timestamps are normalized against `CLOCK_MONOTONIC` anchors per track (`estimateVideoFrame0MonoUs`, `computeSyncedAudioRelPtsUs`) so `BOOTTIME` vs `MONOTONIC` deep-sleep clock offsets cannot cause duration inflation or A/V drift.
- **Safe storage & output (`MediaStoreVideoOutput`)**: checks minimum free space (`50 MB` to start, `30 MB` active floor) and writes final MP4 clips (`LogCam_yyyyMMdd_HHmmss.mp4`) to `Movies/LogCam` via `MediaStore` (`IS_PENDING` finalized cleanly on stop, incomplete entries deleted on failure).

---

## Architecture & Project Structure

Structured cleanly into **Domain**, **Data**, and **Presentation** layers (Unidirectional Data Flow with Kotlin `StateFlow` + `ViewModel`, persisted locally via `SharedPreferences` — no backend):

```text
app/src/main/java/com/example/logcam/
├── core/error/
│   └── AppFailure.kt                        # Typed error codes & user-facing messages
├── domain/
│   ├── model/                               # Pure models (CameraCapabilities, CameraSettings, DebugPerfMetrics, ...)
│   └── repository/                          # CameraRepository & SettingsRepository interfaces
├── data/
│   ├── camera/
│   │   ├── Camera2Engine.kt                 # Camera2 lifecycle, repeating requests, 60 Hz zoom, capture control
│   │   ├── CameraCapabilitiesInspector.kt   # Runtime query of Camera2, StreamConfigurationMap & MediaCodecList
│   │   ├── LogCurve.kt                      # Parametric sRGB ↔ log blend curve + 64-point TonemapCurve builder
│   │   ├── MeteringGeometry.kt              # Tap-to-focus active-array coordinate transformation
│   │   ├── SensorTimestampTracker.kt        # Rolling Camera2 SENSOR_TIMESTAMP interval & drop counter
│   │   ├── WhiteBalanceHelper.kt            # Color correction gain/matrix math
│   │   └── ZoomHelper.kt                    # Cubic ease-in-out interpolation, log slider mapping & crop math
│   ├── local/
│   │   └── LocalSettingsStorage.kt          # SharedPreferences persistence ("logcam_settings")
│   ├── recording/
│   │   ├── MediaStoreVideoOutput.kt         # MediaStore MP4 creation in Movies/LogCam + storage checks
│   │   ├── RecordingMath.kt                 # Muxer orientation hints, monotonic PTS & A/V clock alignment
│   │   └── VideoRecordingPipeline.kt        # Hardware HEVC + 48 kHz AAC encoding & MediaMuxer coordination
│   └── repository/                          # CameraRepositoryImpl & SettingsRepositoryImpl
├── presentation/
│   ├── ui/
│   │   ├── components/
│   │   │   ├── CameraPreviewSurface.kt      # Landscape TextureView matrix transform, tap-to-focus & pinch zoom
│   │   │   ├── ControlDialPanel.kt          # Bottom dial drawer (FMT, EXP, FOC, ZOM, LOG)
│   │   │   ├── DebugPerfPanel.kt            # Debug-only collapsible performance HUD overlay
│   │   │   ├── PermissionErrorOverlay.kt    # Permission & runtime camera failure UI
│   │   │   ├── RightControlRail.kt          # Camera switch, REC/STOP button, LOG ON/OFF curve toggle
│   │   │   ├── TopReadoutBar.kt             # Top status chips & live recording timer / dropped-frame counter
│   │   │   └── ZoomSelectorPill.kt          # Quick 2X/1X capsule + live zoom readout pill
│   │   ├── theme/LogCamTheme.kt             # Dark obsidian & amber camera theme
│   │   └── LogCamScreen.kt                  # Main landscape viewfinder layout
│   └── viewmodel/
│       ├── CameraUiState.kt                 # Immutable screen state
│       ├── CameraViewModel.kt               # State coordination, control validation & persistence
│       ├── ManualStopUtils.kt               # ISO/shutter stop tables
│       └── UiFrameMetricsTracker.kt         # Rolling FrameMetrics UI duration & p95 tracker
└── MainActivity.kt                          # Immersive landscape activity, permissions & lifecycle handling
```

---

## Build, Test & Install

### Requirements
- JDK 11+
- Android SDK (`compileSdk = 36`, `minSdk = 24`, `targetSdk = 36`)
- ADB device connected with USB debugging enabled for on-device installation

### Run unit tests
```bat
gradlew.bat testDebugUnitTest
```
Unit tests cover [`LogCurveTest`](app/src/test/java/com/example/logcam/data/camera/LogCurveTest.kt), [`SensorTimestampTrackerTest`](app/src/test/java/com/example/logcam/data/camera/SensorTimestampTrackerTest.kt), [`ZoomHelperTest`](app/src/test/java/com/example/logcam/data/camera/ZoomHelperTest.kt), [`RecordingMathTest`](app/src/test/java/com/example/logcam/data/recording/RecordingMathTest.kt), [`MeteringGeometryTest`](app/src/test/java/com/example/logcam/data/camera/MeteringGeometryTest.kt), [`WhiteBalanceHelperTest`](app/src/test/java/com/example/logcam/data/camera/WhiteBalanceHelperTest.kt), [`PreviewTransformCalculatorTest`](app/src/test/java/com/example/logcam/presentation/ui/components/PreviewTransformCalculatorTest.kt), [`ManualStopUtilsTest`](app/src/test/java/com/example/logcam/presentation/viewmodel/ManualStopUtilsTest.kt), [`UiFrameMetricsTrackerTest`](app/src/test/java/com/example/logcam/presentation/viewmodel/UiFrameMetricsTrackerTest.kt), and [`CameraViewModelTest`](app/src/test/java/com/example/logcam/presentation/viewmodel/CameraViewModelTest.kt).

### Build & install release APK (`logcam.apk`)
Output APK path: `app\build\outputs\apk\release\logcam.apk`

In Windows Command Prompt (`cmd.exe`):
```bat
call gradlew.bat assembleRelease --offline -x lintVitalAnalyzeRelease -x lintVitalReportRelease -x lintVitalRelease && adb install -r "app\build\outputs\apk\release\logcam.apk"
```

> **Signing note:** `app/build.gradle.kts` currently configures `release` with Android's local `debug` signing key for convenient sideloading on your own device without uninstalling prior debug builds. Replace `signingConfig` with your own `.jks` release keystore before publishing or distributing publicly.

### Performance profiling & benchmarking (Debug vs. Profileable Release)
- **Debug builds (`logcam-debug.apk`)** render a collapsible top-right **`DBG PERF`** overlay (`DebugPerfPanel`) showing rolling `SENSOR_TIMESTAMP` preview FPS, frame drops (`> 1.5x` expected interval), `MediaMuxer` write latency & queue depth, `PowerManager` thermal status, and `FrameMetrics` UI frame p95 / slow %, alongside 2s `LogCamPerf` and `LogCamUiPerf` logcat output.
- **Release builds (`logcam.apk`)** strip `DebugPerfPanel` via `BuildConfig.DEBUG` while exposing `<profileable android:shell="true" />` for `adb shell dumpsys gfxinfo com.example.logcam framestats`.
- Use [`scripts/phase0_benchmark.ps1`](scripts/phase0_benchmark.ps1) to capture 2-minute baseline runs across Preview, `1080p30`, and `4K30` with Log ON/OFF:
```powershell
.\scripts\phase0_benchmark.ps1 -Variant debug -Scenario preview_log_on -DurationSeconds 120
.\scripts\phase0_benchmark.ps1 -Variant release -Scenario preview_log_on -DurationSeconds 120
```
