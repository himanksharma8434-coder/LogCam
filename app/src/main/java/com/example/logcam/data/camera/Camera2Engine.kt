package com.example.logcam.data.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import com.example.logcam.core.error.AppFailure
import com.example.logcam.core.error.FailureFallbackAction
import com.example.logcam.data.recording.InsufficientStorageException
import com.example.logcam.data.recording.RecordingMath
import com.example.logcam.data.recording.StorageSpeedMonitor
import com.example.logcam.data.recording.StrictCodecConfigException
import com.example.logcam.data.recording.VideoRecordingPipeline
import com.example.logcam.domain.model.CameraCapabilities
import com.example.logcam.domain.model.CameraFacing
import com.example.logcam.domain.model.CameraLifecycleState
import com.example.logcam.domain.model.CameraSettings
import com.example.logcam.domain.model.CaptureTelemetry
import com.example.logcam.domain.model.DebugPerfMetrics
import com.example.logcam.domain.model.ExposureMode
import com.example.logcam.domain.model.FocusMode
import com.example.logcam.domain.model.ManualControls
import com.example.logcam.domain.model.RecordingPhase
import com.example.logcam.domain.model.RecordingStatus
import com.example.logcam.domain.model.ThermalState
import com.example.logcam.domain.model.VideoProfileKey
import com.example.logcam.domain.model.WhiteBalanceMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executor

/**
 * Owns Camera2 device/session lifecycle and executes all camera and recording setup
 * off the main thread on a dedicated HandlerThread.
 */
class Camera2Engine(
    private val context: Context,
) {
    private val isDebuggableBuild = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val cameraThread = HandlerThread(
        "LogCamCameraThread",
        Process.THREAD_PRIORITY_URGENT_DISPLAY,
    ).apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val cameraExecutor = Executor { command -> cameraHandler.post(command) }
    private val sensorTimestampTracker = SensorTimestampTracker()

    private val _lifecycleState = MutableStateFlow(CameraLifecycleState.IDLE)
    val lifecycleState: StateFlow<CameraLifecycleState> = _lifecycleState.asStateFlow()

    private val _availableCameras = MutableStateFlow<List<CameraCapabilities>>(emptyList())
    val availableCameras: StateFlow<List<CameraCapabilities>> = _availableCameras.asStateFlow()

    private val _activeCapabilities = MutableStateFlow<CameraCapabilities?>(null)
    val activeCapabilities: StateFlow<CameraCapabilities?> = _activeCapabilities.asStateFlow()

    private val _telemetry = MutableStateFlow(CaptureTelemetry())
    val telemetry: StateFlow<CaptureTelemetry> = _telemetry.asStateFlow()

    private val _failure = MutableStateFlow<AppFailure?>(null)
    val failure: StateFlow<AppFailure?> = _failure.asStateFlow()

    private val _appliedManualControls = MutableStateFlow(ManualControls())
    val appliedManualControls: StateFlow<ManualControls> = _appliedManualControls.asStateFlow()

    private val _recordingStatus = MutableStateFlow(RecordingStatus())
    val recordingStatus: StateFlow<RecordingStatus> = _recordingStatus.asStateFlow()

    private val _appliedZoomRatio = MutableStateFlow(ZoomHelper.ZOOM_1X)
    val appliedZoomRatio: StateFlow<Float> = _appliedZoomRatio.asStateFlow()

    private val _usingOpticalTelephotoLens = MutableStateFlow(false)
    val usingOpticalTelephotoLens: StateFlow<Boolean> = _usingOpticalTelephotoLens.asStateFlow()

    private val _effectiveLogEnabled = MutableStateFlow(true)
    val effectiveLogEnabled: StateFlow<Boolean> = _effectiveLogEnabled.asStateFlow()

    private val _isTapFocusLocked = MutableStateFlow(false)
    val isTapFocusLocked: StateFlow<Boolean> = _isTapFocusLocked.asStateFlow()

    private val _perfMetrics = MutableStateFlow(DebugPerfMetrics())
    val perfMetrics: StateFlow<DebugPerfMetrics> = _perfMetrics.asStateFlow()

    private val _thermalState = MutableStateFlow(readCurrentThermalState())
    val thermalState: StateFlow<ThermalState> = _thermalState.asStateFlow()

    private val thermalListener: Any? = registerThermalListenerIfSupported()

    // Camera-thread owned state.
    private var discoveredCameras: List<InternalCameraInfo> = emptyList()
    private var activePrimaryInfo: InternalCameraInfo? = null
    private var activeCameraInfo: InternalCameraInfo? = null
    private var attachedSurfaceTexture: SurfaceTexture? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var activeSessionPreviewSize: Size? = null
    private var active = false
    private var disposed = false
    private var openGeneration = 0L

    private var requestedFacing = CameraFacing.BACK
    private var logEnabled = true
    private var logStrength = LogCurve.DEFAULT_STRENGTH
    private var allowCompatibilityFallback = false
    private var preferredVideoProfile = VideoProfileKey.UHD_4K_30
    private var manualConfig = ManualControls()
    private var activeAfRegion: MeteringRectangle? = null
    private var tapFocusLocked = false
    private var targetZoomRatio = ZoomHelper.ZOOM_1X
    private var currentZoomRatio = ZoomHelper.ZOOM_1X
    private var activeDiscreteTeleMode = false
    private var zoomAnimStartRatio = ZoomHelper.ZOOM_1X
    private var zoomAnimEndRatio = ZoomHelper.ZOOM_1X
    private var zoomAnimStartElapsedMs = 0L
    private var zoomAnimRunnable: Runnable? = null
    private var zoomChaseTarget = ZoomHelper.ZOOM_1X
    private var zoomChaseRunnable: Runnable? = null

    private var recordingPipeline: VideoRecordingPipeline? = null
    private var encoderSurface: Surface? = null
    private var recordingStartElapsedMs: Long = 0L
    private var droppedFrameCount: Int = 0
    private var activeRecordFps: Int = 30
    private var lastEmittedRecSecond: Long = -1L
    private var lastEmittedDroppedFrames: Int = -1

    private var cachedPreviewBuilder: CaptureRequest.Builder? = null
    private var cachedPreviewDevice: CameraDevice? = null
    private var cachedPreviewSurface: Surface? = null
    private var cachedRecordBuilder: CaptureRequest.Builder? = null
    private var cachedRecordDevice: CameraDevice? = null
    private var cachedRecordPreviewSurface: Surface? = null
    private var cachedRecordEncoderSurface: Surface? = null

    private var cachedCurveStrength: Float = -1f
    private var cachedCurvePoints: Int = -1
    private var cachedTonemapCurve: TonemapCurve? = null

    private var lastReportedIso: Int? = null
    private var lastReportedExposureNs: Long? = null
    private var lastReportedFocusDistance: Float? = null
    private var lastColorTransform: ColorSpaceTransform? = null
    private var lastTelemetryEmitElapsedMs: Long = 0L
    private var lastPerfEmitElapsedMs: Long = 0L
    private var lastPerfLogElapsedMs: Long = 0L

    private val recordingTicker = object : Runnable {
        override fun run() {
            if (disposed || _recordingStatus.value.phase != RecordingPhase.RECORDING) return
            val elapsed = (SystemClock.elapsedRealtime() - recordingStartElapsedMs).coerceAtLeast(0L)
            val sec = elapsed / 1000L
            if (sec != lastEmittedRecSecond || droppedFrameCount != lastEmittedDroppedFrames) {
                lastEmittedRecSecond = sec
                lastEmittedDroppedFrames = droppedFrameCount
                _recordingStatus.value = _recordingStatus.value.copy(
                    elapsedMs = elapsed,
                    droppedFrames = droppedFrameCount,
                )
            }
            cameraHandler.postDelayed(this, 500L)
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            if (session !== captureSession || disposed) return

            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            val exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val focusDist = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
            val colorTransform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)
            val colorGains = result.get(CaptureResult.COLOR_CORRECTION_GAINS)

            if (iso != null) lastReportedIso = iso
            if (exposureNs != null) lastReportedExposureNs = exposureNs
            if (focusDist != null) lastReportedFocusDistance = focusDist
            if (colorTransform != null && manualConfig.awbMode != WhiteBalanceMode.MANUAL) {
                lastColorTransform = colorTransform
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                activeCameraInfo?.publicCapabilities?.isLogicalMultiCamera == true
            ) {
                val physicalId = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
                val primaryId = activeCameraInfo?.publicCapabilities?.cameraId
                if (physicalId != null && primaryId != null) {
                    _usingOpticalTelephotoLens.value = physicalId != primaryId && currentZoomRatio >= 1.6f
                }
            }

            val now = SystemClock.elapsedRealtime()
            if (isDebuggableBuild) {
                val expectedFps = if (recordingPipeline != null) activeRecordFps else 30
                result.get(CaptureResult.SENSOR_TIMESTAMP)?.let { sensorTs ->
                    sensorTimestampTracker.recordFrame(sensorTs, expectedFps)
                }
                if (now - lastPerfEmitElapsedMs >= 500L) {
                    lastPerfEmitElapsedMs = now
                    emitPerfSnapshotLocked(now)
                }
            }

            if (now - lastTelemetryEmitElapsedMs >= 200L) {
                lastTelemetryEmitElapsedMs = now
                val kelvinEstimate = when {
                    manualConfig.awbMode == WhiteBalanceMode.MANUAL -> manualConfig.wbKelvin
                    colorGains != null -> WhiteBalanceHelper.estimateKelvinFromGains(
                        colorGains.red,
                        colorGains.greenEven,
                        colorGains.blue,
                    )
                    else -> null
                }
                val nextTelemetry = CaptureTelemetry(
                    iso = iso,
                    exposureTimeNs = exposureNs,
                    focusDistance = focusDist,
                    aeState = mapAeState(result.get(CaptureResult.CONTROL_AE_STATE)),
                    awbState = mapAwbState(result.get(CaptureResult.CONTROL_AWB_STATE)),
                    afState = mapAfState(result.get(CaptureResult.CONTROL_AF_STATE)),
                    kelvinEstimate = kelvinEstimate,
                )
                if (nextTelemetry != _telemetry.value) {
                    _telemetry.value = nextTelemetry
                }
            }
        }

        override fun onCaptureBufferLost(
            session: CameraCaptureSession,
            request: CaptureRequest,
            target: Surface,
            frameNumber: Long,
        ) {
            if (session === captureSession && target === encoderSurface) {
                droppedFrameCount++
            }
        }
    }

    fun attachSurfaceAndOpen(surfaceTexture: SurfaceTexture, settings: CameraSettings) {
        cameraHandler.post {
            if (disposed) return@post
            attachedSurfaceTexture = surfaceTexture
            requestedFacing = settings.facing
            logEnabled = settings.logEnabled
            logStrength = settings.logStrength.coerceIn(0f, 1f)
            allowCompatibilityFallback = settings.allowCompatibilityFallback
            targetZoomRatio = settings.zoomRatio
            cancelZoomAnimationLocked()
            preferredVideoProfile = settings.preferredVideoProfile
            manualConfig = settings.manualControls
            activeAfRegion = null
            tapFocusLocked = false
            _isTapFocusLocked.value = false
            active = true
            _failure.value = null
            openSelectedCameraLocked(allowFallbackFacing = true)
        }
    }

    fun detachSurface() {
        cameraHandler.post {
            if (disposed) return@post
            stopRecordingLocked(reopenPreview = false, failureOverride = null)
            active = false
            openGeneration++
            attachedSurfaceTexture = null
            closeCameraResourcesLocked()
            _lifecycleState.value = CameraLifecycleState.PAUSED
        }
    }

    fun switchCamera(facing: CameraFacing) {
        cameraHandler.post {
            if (disposed) return@post
            if (recordingPipeline != null || _recordingStatus.value.phase != RecordingPhase.IDLE) {
                _failure.value = AppFailure("RECORDING_LOCKED", "Cannot switch cameras while recording.")
                return@post
            }
            if (attachedSurfaceTexture == null) {
                _failure.value = AppFailure("NO_SURFACE", "Preview surface is not ready yet.")
                return@post
            }
            requestedFacing = facing
            targetZoomRatio = ZoomHelper.ZOOM_1X
            currentZoomRatio = ZoomHelper.ZOOM_1X
            activeDiscreteTeleMode = false
            cancelZoomAnimationLocked()
            _appliedZoomRatio.value = ZoomHelper.ZOOM_1X
            _usingOpticalTelephotoLens.value = false
            activeAfRegion = null
            tapFocusLocked = false
            _isTapFocusLocked.value = false
            lastReportedIso = null
            lastReportedExposureNs = null
            lastReportedFocusDistance = null
            lastColorTransform = null
            _failure.value = null
            active = true
            openSelectedCameraLocked(allowFallbackFacing = false)
        }
    }

    fun updateLogSettings(enabled: Boolean, strength: Float) {
        cameraHandler.post {
            if (disposed) return@post
            if (recordingPipeline != null || _recordingStatus.value.phase != RecordingPhase.IDLE) {
                _failure.value = AppFailure("RECORDING_LOCKED", "Log curve strength is locked while recording.")
                return@post
            }
            val info = activeCameraInfo
            if (enabled && info != null && !info.publicCapabilities.supportsToneCurve) {
                _failure.value = AppFailure(
                    code = "TONEMAP_UNSUPPORTED",
                    message = "Camera ${info.publicCapabilities.cameraId} does not support Log curves (TONEMAP_MODE_CONTRAST_CURVE).",
                    fallbackAction = FailureFallbackAction.DISABLE_LOG_STANDARD,
                    fallbackActionLabel = "Continue in Standard",
                )
                return@post
            }
            logEnabled = enabled
            logStrength = strength.coerceIn(0f, 1f)
            _effectiveLogEnabled.value = enabled && (info?.publicCapabilities?.supportsToneCurve != false)
            _failure.value = null
            try {
                applyPreviewRequestLocked(
                    includeEncoder = encoderSurface != null,
                    dirtyMask = DIRTY_TONEMAP,
                )
            } catch (e: Exception) {
                _failure.value = AppFailure(
                    "APPLY_SETTINGS_FAILED",
                    e.message ?: "Failed to update tone curve.",
                )
            }
        }
    }

    fun updateCompatibilityFallback(enabled: Boolean) {
        cameraHandler.post {
            if (disposed) return@post
            allowCompatibilityFallback = enabled
        }
    }

    fun setZoomRatio(zoomRatio: Float, animate: Boolean = true) {
        cameraHandler.post {
            if (disposed || !active) {
                targetZoomRatio = zoomRatio
                return@post
            }
            val primaryInfo = activePrimaryInfo ?: activeCameraInfo ?: return@post
            val primaryCaps = primaryInfo.publicCapabilities
            val isRecording = recordingPipeline != null || _recordingStatus.value.phase != RecordingPhase.IDLE
            val discreteTele = primaryInfo.opticalTelephotoInfo
            val maxAllowedZoom = if (!isRecording && discreteTele != null) {
                primaryCaps.maxManualZoomRatio
            } else if (activeDiscreteTeleMode) {
                minOf(primaryCaps.maxManualZoomRatio, (activeCameraInfo?.publicCapabilities?.maxZoomRatio ?: 1f) * ZoomHelper.ZOOM_2X)
            } else {
                primaryCaps.maxManualZoomRatio
            }
            val clampedTarget = ZoomHelper.clampZoomRatio(zoomRatio, primaryCaps.minZoomRatio..maxAllowedZoom)
            targetZoomRatio = clampedTarget

            // If an accessible physical non-SYSTEM_CAMERA telephoto lens exists and we are not recording,
            // switch between the primary wide camera and discrete telephoto lens when crossing 2x.
            if (!isRecording && discreteTele != null) {
                val wantDiscreteTele = clampedTarget >= 1.95f
                if (wantDiscreteTele != activeDiscreteTeleMode) {
                    cancelZoomAnimationLocked()
                    activeAfRegion = null
                    Log.d(TAG, "switching accessible physical lens discreteTele=$wantDiscreteTele target=${clampedTarget}x")
                    openSelectedCameraLocked(allowFallbackFacing = false)
                    return@post
                }
            }

            startZoomAnimationLocked(target = clampedTarget, animate = animate)
        }
    }

    fun updateManualControls(controls: ManualControls) {
        cameraHandler.post {
            if (disposed) return@post
            val info = activeCameraInfo
            if (info == null) {
                manualConfig = controls
                _appliedManualControls.value = controls
                return@post
            }
            val caps = info.publicCapabilities
            val validationError = validateManualControls(controls, caps)
            if (validationError != null) {
                _failure.value = validationError
                return@post
            }
            if (controls.afMode != FocusMode.AUTO) {
                activeAfRegion = null
                tapFocusLocked = false
                _isTapFocusLocked.value = false
            }
            val prev = manualConfig
            val normalized = normalizeConfigForCamera(controls, caps, seedFromMetered = true)
            manualConfig = normalized
            _appliedManualControls.value = normalized
            _failure.value = null

            var dirtyMask = 0
            if (prev.aeMode != normalized.aeMode ||
                prev.evCompensationIndex != normalized.evCompensationIndex ||
                prev.iso != normalized.iso ||
                prev.exposureTimeNs != normalized.exposureTimeNs
            ) {
                dirtyMask = dirtyMask or DIRTY_EXPOSURE
            }
            if (prev.awbMode != normalized.awbMode ||
                prev.wbKelvin != normalized.wbKelvin ||
                prev.wbTint != normalized.wbTint
            ) {
                dirtyMask = dirtyMask or DIRTY_WB
            }
            if (prev.afMode != normalized.afMode ||
                prev.focusDistance != normalized.focusDistance
            ) {
                dirtyMask = dirtyMask or DIRTY_FOCUS
            }
            if (dirtyMask == 0) return@post

            try {
                applyPreviewRequestLocked(
                    includeEncoder = encoderSurface != null,
                    dirtyMask = dirtyMask,
                )
            } catch (e: Exception) {
                _failure.value = AppFailure(
                    "APPLY_MANUAL_FAILED",
                    e.message ?: "Failed to apply manual controls.",
                )
            }
        }
    }

    fun triggerTapToFocus(normX: Float, normY: Float, displayRotationDegrees: Int) {
        cameraHandler.post {
            if (disposed || !active) return@post
            if (manualConfig.afMode != FocusMode.AUTO) return@post
            val info = activeCameraInfo ?: return@post
            val caps = info.publicCapabilities
            if (!caps.supportsTapToFocus) return@post
            val bounds = caps.activeArrayBounds ?: return@post

            val session = captureSession ?: return@post
            val device = cameraDevice ?: return@post
            val targetPreview = previewSurface ?: return@post

            val effectiveBounds = ZoomHelper.computeEffectiveAfBounds(
                activeArray = bounds,
                zoomRatio = if (activeDiscreteTeleMode) {
                    (currentZoomRatio / ZoomHelper.ZOOM_2X).coerceAtLeast(ZoomHelper.ZOOM_1X)
                } else {
                    currentZoomRatio
                },
                usesControlZoomRatio = caps.usesControlZoomRatio,
            )
            val box = MeteringGeometry.computeAfMeteringBox(
                normX = normX,
                normY = normY,
                bounds = effectiveBounds,
                sensorOrientation = caps.sensorOrientation,
                displayRotationDegrees = displayRotationDegrees,
                isFrontCamera = caps.facing == CameraFacing.FRONT,
            )
            activeAfRegion = box.toMeteringRectangle()
            val wasLocked = tapFocusLocked
            tapFocusLocked = true
            _isTapFocusLocked.value = true

            try {
                val includeEncoder = encoderSurface != null
                if (wasLocked) {
                    val cancelBuilder = buildCaptureRequestBuilder(
                        device = device,
                        info = info,
                        targetPreview = targetPreview,
                        includeEncoder = includeEncoder,
                    )
                    cancelBuilder.set(
                        CaptureRequest.CONTROL_AF_TRIGGER,
                        CameraMetadata.CONTROL_AF_TRIGGER_CANCEL,
                    )
                    session.capture(cancelBuilder.build(), captureCallback, cameraHandler)
                }

                // Set repeating request first with CONTROL_AF_MODE_AUTO + AF region so the trigger
                // scans directly on the tapped box and locks cleanly instead of drifting back to CAF.
                applyPreviewRequestLocked(
                    includeEncoder = includeEncoder,
                    dirtyMask = DIRTY_FOCUS,
                )

                val triggerBuilder = buildCaptureRequestBuilder(
                    device = device,
                    info = info,
                    targetPreview = targetPreview,
                    includeEncoder = includeEncoder,
                )
                triggerBuilder.set(
                    CaptureRequest.CONTROL_AF_TRIGGER,
                    CameraMetadata.CONTROL_AF_TRIGGER_START,
                )
                session.capture(triggerBuilder.build(), captureCallback, cameraHandler)
                Log.i(
                    TAG,
                    "tapToFocus norm=(${"%.2f".format(normX)},${"%.2f".format(normY)}) " +
                        "box=(${box.x},${box.y},${box.width}x${box.height}) " +
                        "afAuto=${info.supportsTapAfAuto} zoom=${"%.2f".format(currentZoomRatio)}",
                )
            } catch (_: Exception) {
            }
        }
    }

    fun clearTapToFocusLock() {
        cameraHandler.post {
            if (disposed) return@post
            val wasLocked = tapFocusLocked || activeAfRegion != null
            activeAfRegion = null
            tapFocusLocked = false
            _isTapFocusLocked.value = false
            if (!active || !wasLocked || manualConfig.afMode != FocusMode.AUTO) return@post
            val device = cameraDevice ?: return@post
            val session = captureSession ?: return@post
            val targetPreview = previewSurface ?: return@post
            val info = activeCameraInfo ?: return@post
            try {
                val includeEncoder = encoderSurface != null
                applyPreviewRequestLocked(
                    includeEncoder = includeEncoder,
                    dirtyMask = DIRTY_FOCUS,
                )
                val cancelBuilder = buildCaptureRequestBuilder(
                    device = device,
                    info = info,
                    targetPreview = targetPreview,
                    includeEncoder = includeEncoder,
                )
                cancelBuilder.set(
                    CaptureRequest.CONTROL_AF_TRIGGER,
                    CameraMetadata.CONTROL_AF_TRIGGER_CANCEL,
                )
                session.capture(cancelBuilder.build(), captureCallback, cameraHandler)
                Log.i(TAG, "tapToFocus unlocked -> returning to continuous AF")
            } catch (_: Exception) {
            }
        }
    }

    fun updateVideoProfile(profile: VideoProfileKey) {
        cameraHandler.post {
            if (disposed) return@post
            if (recordingPipeline != null || _recordingStatus.value.phase != RecordingPhase.IDLE) {
                _failure.value = AppFailure("RECORDING_LOCKED", "Video resolution and FPS are locked while recording.")
                return@post
            }
            val info = activeCameraInfo
            if (info != null && info.publicCapabilities.profileFor(profile) == null) {
                val fallback = info.publicCapabilities.recommendedFallbackProfile(profile)
                _failure.value = AppFailure(
                    code = "VIDEO_PROFILE_UNSUPPORTED",
                    message = "${profile.label} is not supported on camera ${info.publicCapabilities.cameraId}.",
                    fallbackAction = if (fallback != null) FailureFallbackAction.SWITCH_VIDEO_PROFILE else null,
                    fallbackActionLabel = fallback?.let { "Use ${it.label}" },
                )
                return@post
            }
            preferredVideoProfile = profile
            _failure.value = null

            val device = cameraDevice
            val st = attachedSurfaceTexture
            if (info != null && device != null && st != null && active) {
                val desiredPreview = info.publicCapabilities.previewSizeFor(profile.aspectRatio)
                if (desiredPreview != activeSessionPreviewSize) {
                    try {
                        captureSession?.stopRepeating()
                    } catch (_: Exception) {
                    }
                    try {
                        captureSession?.close()
                    } catch (_: Exception) {
                    }
                    captureSession = null
                    try {
                        previewSurface?.release()
                    } catch (_: Exception) {
                    }
                    st.setDefaultBufferSize(desiredPreview.width, desiredPreview.height)
                    val freshSurface = Surface(st).also { previewSurface = it }
                    activeSessionPreviewSize = desiredPreview
                    recreateCaptureSessionLocked(
                        device = device,
                        info = info,
                        targets = listOf(freshSurface),
                        generation = openGeneration,
                        onReady = {
                            try {
                                applyPreviewRequestLocked(includeEncoder = false)
                                _failure.value = null
                            } catch (e: Exception) {
                                _failure.value = AppFailure(
                                    "SESSION_CONFIG_FAILED",
                                    e.message ?: "Failed to update preview ratio.",
                                )
                            }
                        },
                        onFailed = { code, msg ->
                            _failure.value = AppFailure(code, msg)
                        },
                    )
                } else {
                    try {
                        applyPreviewRequestLocked(includeEncoder = false, dirtyMask = DIRTY_EXPOSURE)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    fun startRecording(displayRotationDegrees: Int, allowCompatibilityRetry: Boolean = false) {
        cameraHandler.post {
            if (disposed) return@post
            if (_recordingStatus.value.phase != RecordingPhase.IDLE || recordingPipeline != null) {
                return@post
            }
            val device = cameraDevice
            val preview = previewSurface
            val info = activeCameraInfo
            if (!active || device == null || preview == null || info == null) {
                _failure.value = AppFailure("NOT_READY", "Camera preview must be active before recording.")
                return@post
            }
            if (!hasAudioPermission()) {
                _failure.value = AppFailure(
                    "AUDIO_PERMISSION_DENIED",
                    "Microphone permission is required to record audio.",
                )
                return@post
            }

            val caps = info.publicCapabilities
            val allowFallbackNow = allowCompatibilityFallback || allowCompatibilityRetry
            var profile = caps.profileFor(preferredVideoProfile)
                ?: if (allowFallbackNow) {
                    caps.recommendedFallbackProfile(preferredVideoProfile)
                } else {
                    val fallback = caps.recommendedFallbackProfile(preferredVideoProfile)
                    _failure.value = AppFailure(
                        code = "VIDEO_PROFILE_UNSUPPORTED",
                        message = "${preferredVideoProfile.label} is not supported on Camera ${caps.cameraId}.",
                        fallbackAction = if (fallback != null) FailureFallbackAction.SWITCH_VIDEO_PROFILE else null,
                        fallbackActionLabel = fallback?.let { "Switch to ${it.label}" },
                    )
                    return@post
                }
            if (profile == null) {
                _failure.value = AppFailure(
                    "VIDEO_PROFILE_UNSUPPORTED",
                    "Camera ${caps.cameraId} or available video encoders do not support any recording profile.",
                )
                return@post
            }

            val sustainedWriteBps = StorageSpeedMonitor.measureSustainedWriteBpsCached(context)
            val requiredWriteBps = (profile.targetBitrateBps * 1.25).toLong()
            if (sustainedWriteBps in 1L until requiredWriteBps) {
                val lowerProfile = caps.supportedVideoProfiles
                    .filter { it.targetBitrateBps < profile.targetBitrateBps }
                    .maxByOrNull { it.targetBitrateBps }
                val measuredMbps = (sustainedWriteBps / 1_000_000.0).toInt().coerceAtLeast(1)
                val requiredMbps = (requiredWriteBps / 1_000_000.0).toInt().coerceAtLeast(1)
                if (allowFallbackNow && lowerProfile != null) {
                    Log.w(
                        TAG,
                        "Storage write ${measuredMbps}Mbps < ${requiredMbps}Mbps needed for ${profile.label}; " +
                            "stepping down to ${lowerProfile.label}",
                    )
                    profile = lowerProfile
                } else {
                    _failure.value = AppFailure(
                        code = "STORAGE_TOO_SLOW",
                        message = "Storage speed (~${measuredMbps} Mbps) cannot safely sustain ${profile.label} (${requiredMbps} Mbps needed).",
                        fallbackAction = if (lowerProfile != null) FailureFallbackAction.SWITCH_VIDEO_PROFILE else null,
                        fallbackActionLabel = lowerProfile?.let { "Switch to ${it.label}" },
                    )
                    return@post
                }
            }
            val audioCap = caps.audioCapability ?: run {
                val fallbackAudio = caps.fallbackAudioCapability
                if (fallbackAudio != null && allowFallbackNow) {
                    fallbackAudio
                } else if (fallbackAudio != null) {
                    val khzLabel = String.format(java.util.Locale.US, "%.1f kHz", fallbackAudio.sampleRateHz / 1000.0)
                    _failure.value = AppFailure(
                        code = "AUDIO_SAMPLE_RATE_UNSUPPORTED",
                        message = "48 kHz AAC encoder unavailable; $khzLabel AAC is supported on this device.",
                        fallbackAction = FailureFallbackAction.ENABLE_AUDIO_44K_FALLBACK,
                        fallbackActionLabel = "Record with $khzLabel Audio",
                    )
                    return@post
                } else {
                    null
                }
            }
            if (audioCap == null) {
                _failure.value = AppFailure(
                    "AUDIO_ENCODER_UNSUPPORTED",
                    "Device does not expose a compatible AAC audio encoder.",
                )
                return@post
            }

            _failure.value = null
            _recordingStatus.value = _recordingStatus.value.copy(
                phase = RecordingPhase.STARTING,
                elapsedMs = 0L,
                droppedFrames = 0,
            )

            val orientationHint = RecordingMath.computeMuxerOrientationHint(
                sensorOrientation = caps.sensorOrientation,
                displayRotationDegrees = displayRotationDegrees,
                facing = caps.facing,
            )

            val pipeline = VideoRecordingPipeline(
                context = context,
                videoProfile = profile,
                audioCapability = audioCap,
                timestampSourceRealtime = caps.timestampSourceRealtime,
                orientationHintDegrees = orientationHint,
                allowCompatibilityFallback = allowFallbackNow,
                onStorageLow = { msg ->
                    cameraHandler.post {
                        stopRecordingLocked(
                            reopenPreview = active && cameraDevice != null,
                            failureOverride = AppFailure("STORAGE_LOW", msg),
                        )
                    }
                },
                onPipelineError = { code, msg ->
                    cameraHandler.post {
                        stopRecordingLocked(
                            reopenPreview = active && cameraDevice != null,
                            failureOverride = AppFailure(code, msg),
                        )
                    }
                },
            )

            val encSurface = try {
                pipeline.prepare()
            } catch (e: InsufficientStorageException) {
                _recordingStatus.value = RecordingStatus(phase = RecordingPhase.IDLE)
                _failure.value = AppFailure("LOW_STORAGE", e.message ?: "Insufficient storage.")
                return@post
            } catch (e: SecurityException) {
                _recordingStatus.value = RecordingStatus(phase = RecordingPhase.IDLE)
                _failure.value = AppFailure("AUDIO_PERMISSION_DENIED", e.message ?: "Microphone permission denied.")
                return@post
            } catch (e: StrictCodecConfigException) {
                _recordingStatus.value = RecordingStatus(phase = RecordingPhase.IDLE)
                _failure.value = AppFailure(
                    code = "RECORD_CODEC_STRICT_FAILED",
                    message = e.message ?: "Hardware encoder rejected strict BT.709/profile recording options.",
                    fallbackAction = FailureFallbackAction.RETRY_RELAXED_CODEC,
                    fallbackActionLabel = "Retry Compat Encoding",
                )
                return@post
            } catch (e: Exception) {
                _recordingStatus.value = RecordingStatus(phase = RecordingPhase.IDLE)
                _failure.value = AppFailure(
                    "RECORD_INIT_FAILED",
                    e.message ?: "Failed to initialize ${profile.codec.label}/AAC recording pipeline.",
                )
                return@post
            }

            recordingPipeline = pipeline
            encoderSurface = encSurface
            activeRecordFps = profile.fps
            droppedFrameCount = 0

            val generation = openGeneration
            recreateCaptureSessionLocked(
                device = device,
                info = info,
                targets = listOf(preview, encSurface),
                generation = generation,
                onReady = {
                    if (recordingPipeline !== pipeline || !active || disposed) {
                        pipeline.releaseOnFailure()
                        recordingPipeline = null
                        encoderSurface = null
                        _recordingStatus.value = RecordingStatus(phase = RecordingPhase.IDLE)
                        return@recreateCaptureSessionLocked
                    }
                    try {
                        sensorTimestampTracker.reset()
                        pipeline.startEncoding()
                        lastEmittedRecSecond = 0L
                        lastEmittedDroppedFrames = 0
                        applyPreviewRequestLocked(includeEncoder = true, dirtyMask = DIRTY_ALL)
                        recordingStartElapsedMs = SystemClock.elapsedRealtime()
                        _recordingStatus.value = RecordingStatus(
                            phase = RecordingPhase.RECORDING,
                            elapsedMs = 0L,
                            droppedFrames = 0,
                        )
                        cameraHandler.removeCallbacks(recordingTicker)
                        cameraHandler.postDelayed(recordingTicker, 500L)
                    } catch (e: Exception) {
                        stopRecordingLocked(
                            reopenPreview = active && cameraDevice != null,
                            failureOverride = AppFailure(
                                "RECORD_START_FAILED",
                                e.message ?: "Failed to start recording request.",
                            ),
                        )
                    }
                },
                onFailed = { code, msg ->
                    pipeline.releaseOnFailure()
                    recordingPipeline = null
                    encoderSurface = null
                    _recordingStatus.value = RecordingStatus(phase = RecordingPhase.IDLE)
                    _failure.value = AppFailure(code, msg)
                    if (active && cameraDevice === device && previewSurface != null) {
                        recreateCaptureSessionLocked(
                            device = device,
                            info = info,
                            targets = listOf(preview),
                            generation = openGeneration,
                            onReady = { applyPreviewRequestLocked(includeEncoder = false) },
                            onFailed = { _, _ -> },
                        )
                    }
                },
            )
        }
    }

    fun stopRecording() {
        cameraHandler.post {
            if (disposed) return@post
            stopRecordingLocked(
                reopenPreview = active && cameraDevice != null && previewSurface != null,
                failureOverride = null,
            )
        }
    }

    fun clearFailure() {
        cameraHandler.post {
            _failure.value = null
        }
    }

    fun pause() {
        cameraHandler.post {
            if (disposed) return@post
            stopRecordingLocked(reopenPreview = false, failureOverride = null)
            val wasActive = active || cameraDevice != null || captureSession != null
            active = false
            openGeneration++
            closeCameraResourcesLocked()
            if (wasActive) {
                _lifecycleState.value = CameraLifecycleState.PAUSED
            }
        }
    }

    fun resume(settings: CameraSettings) {
        cameraHandler.post {
            if (disposed) return@post
            val surface = attachedSurfaceTexture ?: return@post
            if (active && cameraDevice != null && captureSession != null) {
                return@post
            }
            requestedFacing = settings.facing
            logEnabled = settings.logEnabled
            logStrength = settings.logStrength.coerceIn(0f, 1f)
            allowCompatibilityFallback = settings.allowCompatibilityFallback
            targetZoomRatio = settings.zoomRatio
            cancelZoomAnimationLocked()
            preferredVideoProfile = settings.preferredVideoProfile
            manualConfig = settings.manualControls
            activeAfRegion = null
            tapFocusLocked = false
            _isTapFocusLocked.value = false
            active = true
            _failure.value = null
            attachedSurfaceTexture = surface
            openSelectedCameraLocked(allowFallbackFacing = true)
        }
    }

    fun release() {
        cameraHandler.post {
            if (disposed) return@post
            disposed = true
            unregisterThermalListenerIfSupported()
            stopRecordingLocked(reopenPreview = false, failureOverride = null)
            active = false
            openGeneration++
            attachedSurfaceTexture = null
            closeCameraResourcesLocked()
            _lifecycleState.value = CameraLifecycleState.IDLE
            cameraThread.quitSafely()
        }
    }

    private fun stopRecordingLocked(
        reopenPreview: Boolean,
        failureOverride: AppFailure?,
    ) {
        val pipeline = recordingPipeline ?: return
        cameraHandler.removeCallbacks(recordingTicker)
        _recordingStatus.value = _recordingStatus.value.copy(phase = RecordingPhase.STOPPING)
        encoderSurface = null

        try {
            if (cameraDevice != null && captureSession != null && previewSurface != null) {
                applyPreviewRequestLocked(includeEncoder = false)
            }
        } catch (_: Exception) {
        }

        val savedName = pipeline.stopAndFinalize()
        recordingPipeline = null
        if (isDebuggableBuild) {
            sensorTimestampTracker.reset()
            emitPerfSnapshotLocked(SystemClock.elapsedRealtime())
        }

        _recordingStatus.value = RecordingStatus(
            phase = RecordingPhase.IDLE,
            elapsedMs = 0L,
            droppedFrames = 0,
            lastSavedDisplayName = savedName,
        )

        if (failureOverride != null) {
            _failure.value = if (savedName != null && failureOverride.code == "STORAGE_LOW") {
                AppFailure(
                    failureOverride.code,
                    "${failureOverride.message} Clip saved safely as $savedName.",
                )
            } else {
                failureOverride
            }
        }

        val device = cameraDevice
        val preview = previewSurface
        val info = activeCameraInfo
        if (reopenPreview && !disposed && active && device != null && preview != null && info != null) {
            recreateCaptureSessionLocked(
                device = device,
                info = info,
                targets = listOf(preview),
                generation = openGeneration,
                onReady = {
                    try {
                        applyPreviewRequestLocked(includeEncoder = false)
                    } catch (e: Exception) {
                        _failure.value = AppFailure(
                            "PREVIEW_RESTORE_FAILED",
                            e.message ?: "Failed to restore preview after recording.",
                        )
                    }
                },
                onFailed = { code, msg ->
                    _failure.value = AppFailure(code, msg)
                },
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSelectedCameraLocked(allowFallbackFacing: Boolean) {
        val surfaceTexture = attachedSurfaceTexture ?: return
        if (!hasCameraPermission()) {
            _lifecycleState.value = CameraLifecycleState.ERROR
            _failure.value = AppFailure("PERMISSION_DENIED", "Camera permission is required.")
            return
        }

        closeCameraResourcesLocked()
        sensorTimestampTracker.reset()
        val generation = ++openGeneration

        try {
            val cameras = CameraCapabilitiesInspector.discoverMainCameras(cameraManager)
            discoveredCameras = cameras
            _availableCameras.value = cameras.map { it.publicCapabilities }

            if (cameras.isEmpty()) {
                _lifecycleState.value = CameraLifecycleState.ERROR
                _failure.value = AppFailure(
                    "CAMERA_UNAVAILABLE",
                    "No compatible main back or front camera found on this device.",
                )
                return
            }

            val selected = cameras.firstOrNull { it.publicCapabilities.facing == requestedFacing }
                ?: if (allowFallbackFacing) cameras.first() else null

            if (selected == null) {
                _lifecycleState.value = CameraLifecycleState.ERROR
                _failure.value = AppFailure(
                    "CAMERA_UNAVAILABLE",
                    "Requested ${requestedFacing.wireValue} camera is not available.",
                )
                return
            }

            val primaryCaps = selected.publicCapabilities
            val teleCandidate = selected.opticalTelephotoInfo
            val useDiscreteTele = teleCandidate != null && targetZoomRatio >= 1.95f
            val openTarget = if (useDiscreteTele) teleCandidate!! else selected
            val openCaps = openTarget.publicCapabilities

            if (logEnabled && !openCaps.supportsToneCurve) {
                if (allowCompatibilityFallback) {
                    _effectiveLogEnabled.value = false
                } else {
                    _effectiveLogEnabled.value = false
                    _lifecycleState.value = CameraLifecycleState.ERROR
                    _failure.value = AppFailure(
                        code = "TONEMAP_UNSUPPORTED",
                        message = "Camera ${openCaps.cameraId} does not support Log curves (TONEMAP_MODE_CONTRAST_CURVE).",
                        fallbackAction = FailureFallbackAction.DISABLE_LOG_STANDARD,
                        fallbackActionLabel = "Continue in Standard",
                    )
                    return
                }
            } else {
                _effectiveLogEnabled.value = logEnabled && openCaps.supportsToneCurve
            }

            activePrimaryInfo = selected
            activeCameraInfo = openTarget
            activeDiscreteTeleMode = useDiscreteTele
            val exposedCapabilities = if (useDiscreteTele) {
                openCaps.copy(
                    zoomRatioRange = primaryCaps.zoomRatioRange,
                    opticalTelephotoCameraId = primaryCaps.opticalTelephotoCameraId,
                    opticalTelephotoFocalLengthMm = primaryCaps.opticalTelephotoFocalLengthMm,
                )
            } else {
                primaryCaps
            }
            _activeCapabilities.value = exposedCapabilities
            requestedFacing = primaryCaps.facing

            if (useDiscreteTele) {
                val teleMax = minOf(primaryCaps.maxManualZoomRatio, openCaps.maxZoomRatio * ZoomHelper.ZOOM_2X)
                val resolvedTotal = ZoomHelper.clampZoomRatio(targetZoomRatio, ZoomHelper.ZOOM_2X..teleMax)
                targetZoomRatio = resolvedTotal
                currentZoomRatio = resolvedTotal
                _appliedZoomRatio.value = resolvedTotal
                _usingOpticalTelephotoLens.value = true
            } else {
                val resolvedZoom = ZoomHelper.clampZoomRatio(targetZoomRatio, openCaps.minZoomRatio..openCaps.maxManualZoomRatio)
                targetZoomRatio = resolvedZoom
                currentZoomRatio = resolvedZoom
                _appliedZoomRatio.value = resolvedZoom
                _usingOpticalTelephotoLens.value = false
            }

            Log.d(
                TAG,
                "openCamera id=${openCaps.cameraId} facing=${primaryCaps.facing} " +
                    "focal=${openCaps.focalLengthMm}mm zoomRange=${primaryCaps.zoomRatioRange} " +
                    "controlZoom=${openCaps.usesControlZoomRatio} logicalMultiCam=${openCaps.isLogicalMultiCamera} " +
                    "physCount=${openCaps.physicalLensCount} opticalTeleId=${primaryCaps.opticalTelephotoCameraId} " +
                    "activeZoom=$currentZoomRatio discreteTele=$activeDiscreteTeleMode",
            )

            val normalized = normalizeConfigForCamera(manualConfig, openCaps, seedFromMetered = false)
            manualConfig = normalized
            _appliedManualControls.value = normalized

            _lifecycleState.value = CameraLifecycleState.OPENING

            val initialPreviewSize = openCaps.previewSizeFor(preferredVideoProfile.aspectRatio)
            activeSessionPreviewSize = initialPreviewSize
            surfaceTexture.setDefaultBufferSize(initialPreviewSize.width, initialPreviewSize.height)
            val targetSurface = Surface(surfaceTexture).also { previewSurface = it }

            cameraManager.openCamera(
                openCaps.cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        if (!active || disposed || generation != openGeneration) {
                            device.close()
                            return
                        }
                        cameraDevice = device
                        recreateCaptureSessionLocked(
                            device = device,
                            info = openTarget,
                            targets = listOf(targetSurface),
                            generation = generation,
                            onReady = {
                                try {
                                    applyPreviewRequestLocked(includeEncoder = false)
                                    _failure.value = null
                                    _lifecycleState.value = CameraLifecycleState.READY
                                } catch (e: Exception) {
                                    _lifecycleState.value = CameraLifecycleState.ERROR
                                    _failure.value = AppFailure(
                                        "SESSION_CONFIG_FAILED",
                                        e.message ?: "Failed to start repeating request.",
                                    )
                                }
                            },
                            onFailed = { code, msg ->
                                _lifecycleState.value = CameraLifecycleState.ERROR
                                _failure.value = AppFailure(code, msg)
                            },
                        )
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        val isCurrent = cameraDevice === device || generation == openGeneration
                        if (isCurrent) {
                            stopRecordingLocked(
                                reopenPreview = false,
                                failureOverride = null,
                            )
                        }
                        device.close()
                        if (isCurrent) {
                            cancelZoomAnimationLocked()
                            cameraDevice = null
                            captureSession = null
                            previewSurface?.release()
                            previewSurface = null
                            _lifecycleState.value = CameraLifecycleState.DISCONNECTED
                            _failure.value = AppFailure(
                                "CAMERA_DISCONNECTED",
                                "Camera ${openCaps.cameraId} disconnected.",
                            )
                        }
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        val isCurrent = cameraDevice === device || generation == openGeneration
                        if (isCurrent) {
                            stopRecordingLocked(
                                reopenPreview = false,
                                failureOverride = null,
                            )
                        }
                        device.close()
                        if (isCurrent) {
                            cancelZoomAnimationLocked()
                            cameraDevice = null
                            captureSession = null
                            previewSurface?.release()
                            previewSurface = null
                            _lifecycleState.value = CameraLifecycleState.ERROR
                            _failure.value = AppFailure(
                                "CAMERA_ERROR",
                                "Camera ${openCaps.cameraId} failed with Camera2 error $error.",
                            )
                        }
                    }
                },
                cameraHandler,
            )
        } catch (e: CameraAccessException) {
            _lifecycleState.value = CameraLifecycleState.ERROR
            _failure.value = AppFailure(
                "CAMERA_ACCESS_ERROR",
                "Camera access error: ${e.message ?: e.reason}",
            )
        } catch (e: SecurityException) {
            _lifecycleState.value = CameraLifecycleState.ERROR
            _failure.value = AppFailure("PERMISSION_DENIED", "Camera permission denied.")
        } catch (e: Exception) {
            _lifecycleState.value = CameraLifecycleState.ERROR
            _failure.value = AppFailure(
                "CAMERA_OPEN_FAILED",
                e.message ?: "Unexpected error opening camera.",
            )
        }
    }

    private fun recreateCaptureSessionLocked(
        device: CameraDevice,
        info: InternalCameraInfo,
        targets: List<Surface>,
        generation: Long,
        onReady: () -> Unit,
        onFailed: (String, String) -> Unit,
    ) {
        try {
            captureSession?.stopRepeating()
        } catch (_: Exception) {
        }
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        invalidateRequestBuildersLocked()

        val caps = info.publicCapabilities
        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!active || disposed || cameraDevice !== device || generation != openGeneration) {
                    try {
                        session.close()
                    } catch (_: Exception) {
                    }
                    return
                }
                captureSession = session
                onReady()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                val failSize = activeSessionPreviewSize ?: caps.previewSize
                onFailed(
                    "SESSION_CONFIG_FAILED",
                    "Capture session configuration failed for ${failSize.width}x${failSize.height}.",
                )
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val outputConfigs = targets.map { OutputConfiguration(it) }
                val config = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    outputConfigs,
                    cameraExecutor,
                    stateCallback,
                )
                device.createCaptureSession(config)
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(targets, stateCallback, cameraHandler)
            }
        } catch (e: Exception) {
            onFailed(
                "SESSION_CONFIG_FAILED",
                e.message ?: "Failed to create capture session.",
            )
        }
    }

    private fun invalidateRequestBuildersLocked() {
        cachedPreviewBuilder = null
        cachedPreviewDevice = null
        cachedPreviewSurface = null
        cachedRecordBuilder = null
        cachedRecordDevice = null
        cachedRecordPreviewSurface = null
        cachedRecordEncoderSurface = null
    }

    private fun buildCaptureRequestBuilder(
        device: CameraDevice,
        info: InternalCameraInfo,
        targetPreview: Surface,
        includeEncoder: Boolean,
    ): CaptureRequest.Builder {
        val builder = createBaseCaptureRequestBuilder(device, info, targetPreview, includeEncoder)
        applySettingsToBuilder(builder, info, isRecordRequest = includeEncoder && encoderSurface != null, dirtyMask = DIRTY_ALL)
        return builder
    }

    private fun createBaseCaptureRequestBuilder(
        device: CameraDevice,
        info: InternalCameraInfo,
        targetPreview: Surface,
        includeEncoder: Boolean,
    ): CaptureRequest.Builder {
        val caps = info.publicCapabilities
        val targetEncoder = if (includeEncoder) encoderSurface else null
        val template = if (targetEncoder != null) {
            CameraDevice.TEMPLATE_RECORD
        } else {
            CameraDevice.TEMPLATE_PREVIEW
        }

        return device.createCaptureRequest(template).apply {
            addTarget(targetPreview)
            if (targetEncoder != null) {
                addTarget(targetEncoder)
            }
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)

            if (caps.supportsEdgeOff) {
                set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
            }
            if (caps.supportsNoiseReductionOff) {
                set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
            }
            if (caps.supportsVideoStabilizationOff) {
                set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
                )
            }
        }
    }

    private fun applySettingsToBuilder(
        builder: CaptureRequest.Builder,
        info: InternalCameraInfo,
        isRecordRequest: Boolean,
        dirtyMask: Int,
    ) {
        if ((dirtyMask and DIRTY_EXPOSURE) != 0) {
            applyExposureSettings(builder, info, isRecordRequest = isRecordRequest)
        }
        if ((dirtyMask and DIRTY_WB) != 0) {
            applyWhiteBalanceSettings(builder, info)
        }
        if ((dirtyMask and DIRTY_FOCUS) != 0) {
            applyFocusSettings(builder, info)
        }
        if ((dirtyMask and DIRTY_TONEMAP) != 0) {
            applyToneCurveSettings(builder, info)
        }
        if ((dirtyMask and DIRTY_ZOOM) != 0) {
            applyZoomSettings(builder, info)
        }
    }

    private fun applyPreviewRequestLocked(
        includeEncoder: Boolean,
        dirtyMask: Int = DIRTY_ALL,
    ) {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val targetPreview = previewSurface ?: return
        val info = activeCameraInfo ?: return
        val activeEncoder = if (includeEncoder) encoderSurface else null
        val useRecordBuilder = activeEncoder != null

        val builder: CaptureRequest.Builder
        val effectiveMask: Int
        if (useRecordBuilder) {
            val cached = cachedRecordBuilder
            if (cached != null &&
                cachedRecordDevice === device &&
                cachedRecordPreviewSurface === targetPreview &&
                cachedRecordEncoderSurface === activeEncoder
            ) {
                builder = cached
                effectiveMask = dirtyMask
            } else {
                builder = createBaseCaptureRequestBuilder(device, info, targetPreview, includeEncoder = true)
                cachedRecordBuilder = builder
                cachedRecordDevice = device
                cachedRecordPreviewSurface = targetPreview
                cachedRecordEncoderSurface = activeEncoder
                effectiveMask = DIRTY_ALL
            }
        } else {
            val cached = cachedPreviewBuilder
            if (cached != null &&
                cachedPreviewDevice === device &&
                cachedPreviewSurface === targetPreview
            ) {
                builder = cached
                effectiveMask = dirtyMask
            } else {
                builder = createBaseCaptureRequestBuilder(device, info, targetPreview, includeEncoder = false)
                cachedPreviewBuilder = builder
                cachedPreviewDevice = device
                cachedPreviewSurface = targetPreview
                effectiveMask = DIRTY_ALL
            }
        }

        applySettingsToBuilder(builder, info, isRecordRequest = useRecordBuilder, dirtyMask = effectiveMask)
        session.setRepeatingRequest(builder.build(), captureCallback, cameraHandler)
    }

    private fun applyExposureSettings(
        builder: CaptureRequest.Builder,
        info: InternalCameraInfo,
        isRecordRequest: Boolean,
    ) {
        val caps = info.publicCapabilities
        val fps = if (isRecordRequest) {
            activeRecordFps
        } else {
            val profileFps = caps.profileFor(preferredVideoProfile)?.fps ?: 30
            if (_thermalState.value.shouldReducePreviewLoad) minOf(profileFps, 30) else profileFps
        }

        if (manualConfig.aeMode == ExposureMode.MANUAL && caps.supportsManualExposure) {
            val isoRange = caps.isoRange!!
            val expRange = caps.exposureTimeRangeNs!!
            val targetIso = (manualConfig.iso ?: lastReportedIso ?: ManualControls.DEFAULT_ISO)
                .coerceIn(isoRange.first, isoRange.last)
            val clampedTiming = CameraTimingHelper.clampExposureForTargetFps(
                requestedExposureNs = manualConfig.exposureTimeNs,
                fps = fps,
                sensorExposureRangeNs = expRange,
                maxFrameDurationNs = caps.maxFrameDurationNs,
            )

            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            if (caps.aeLockAvailable) {
                builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            }
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, targetIso)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedTiming.exposureTimeNs)
            builder.set(CaptureRequest.SENSOR_FRAME_DURATION, clampedTiming.frameDurationNs)
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            if (caps.aeLockAvailable) {
                builder.set(CaptureRequest.CONTROL_AE_LOCK, manualConfig.aeMode == ExposureMode.LOCK)
            }
            caps.aeCompensationRange?.let { range ->
                val clampedEv = manualConfig.evCompensationIndex.coerceIn(range.first, range.last)
                builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampedEv)
            }
            val fpsRange = info.recordFpsRangeFor(fps) ?: info.previewFpsRange
            fpsRange?.let {
                builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it)
            }
        }
    }

    private fun applyWhiteBalanceSettings(builder: CaptureRequest.Builder, info: InternalCameraInfo) {
        val caps = info.publicCapabilities
        if (manualConfig.awbMode == WhiteBalanceMode.MANUAL && caps.supportsManualWhiteBalance) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            if (caps.awbLockAvailable) {
                builder.set(CaptureRequest.CONTROL_AWB_LOCK, false)
            }
            builder.set(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX,
            )
            builder.set(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                WhiteBalanceHelper.kelvinToGains(
                    kelvin = manualConfig.wbKelvin,
                    calibration = info.wbCalibration,
                    tint = manualConfig.wbTint,
                ).toRggbChannelVector(),
            )
            lastColorTransform?.let {
                builder.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, it)
            }
            return
        }

        val awbConstant = when (manualConfig.awbMode) {
            WhiteBalanceMode.DAYLIGHT -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
            WhiteBalanceMode.CLOUDY -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            WhiteBalanceMode.SHADE -> CameraMetadata.CONTROL_AWB_MODE_SHADE
            WhiteBalanceMode.INCANDESCENT -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
            WhiteBalanceMode.FLUORESCENT -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
            WhiteBalanceMode.WARM_FLUORESCENT -> CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT
            WhiteBalanceMode.TWILIGHT -> CameraMetadata.CONTROL_AWB_MODE_TWILIGHT
            else -> CameraMetadata.CONTROL_AWB_MODE_AUTO
        }
        builder.set(CaptureRequest.CONTROL_AWB_MODE, awbConstant)
        if (caps.awbLockAvailable) {
            builder.set(CaptureRequest.CONTROL_AWB_LOCK, manualConfig.awbMode == WhiteBalanceMode.LOCK)
        }
        info.preferredStandardColorCorrectionMode?.let {
            builder.set(CaptureRequest.COLOR_CORRECTION_MODE, it)
        }
    }

    private fun applyFocusSettings(builder: CaptureRequest.Builder, info: InternalCameraInfo) {
        val caps = info.publicCapabilities
        if (info.preferredAutoAfMode == null && !caps.supportsManualFocus) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            return
        }
        when (manualConfig.afMode) {
            FocusMode.MANUAL, FocusMode.LOCK -> {
                if (caps.supportsManualFocus) {
                    val maxDist = caps.minimumFocusDistance ?: 0f
                    builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                    builder.set(
                        CaptureRequest.LENS_FOCUS_DISTANCE,
                        manualConfig.focusDistance.coerceIn(0f, maxDist),
                    )
                }
            }

            FocusMode.AUTO -> {
                val autoMode = if (tapFocusLocked && info.supportsTapAfAuto) {
                    CameraMetadata.CONTROL_AF_MODE_AUTO
                } else {
                    info.preferredAutoAfMode ?: CameraMetadata.CONTROL_AF_MODE_OFF
                }
                builder.set(CaptureRequest.CONTROL_AF_MODE, autoMode)
                if (caps.maxAfRegions > 0) {
                    activeAfRegion?.let {
                        builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(it))
                    }
                }
            }
        }
    }

    private fun applyToneCurveSettings(builder: CaptureRequest.Builder, info: InternalCameraInfo) {
        val caps = info.publicCapabilities
        if (logEnabled && caps.supportsToneCurve) {
            builder.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
            val cached = cachedTonemapCurve
            val curve = if (cached != null &&
                cachedCurveStrength == logStrength &&
                cachedCurvePoints == caps.maxCurvePoints
            ) {
                cached
            } else {
                LogCurve.toTonemapCurve(logStrength, caps.maxCurvePoints).also {
                    cachedCurveStrength = logStrength
                    cachedCurvePoints = caps.maxCurvePoints
                    cachedTonemapCurve = it
                }
            }
            builder.set(CaptureRequest.TONEMAP_CURVE, curve)
        } else {
            val standardMode = when {
                info.availableToneMapModes.contains(CameraMetadata.TONEMAP_MODE_HIGH_QUALITY) ->
                    CameraMetadata.TONEMAP_MODE_HIGH_QUALITY
                info.availableToneMapModes.contains(CameraMetadata.TONEMAP_MODE_FAST) ->
                    CameraMetadata.TONEMAP_MODE_FAST
                else -> null
            }
            if (standardMode != null) {
                builder.set(CaptureRequest.TONEMAP_MODE, standardMode)
            }
        }
    }

    private fun validateManualControls(
        controls: ManualControls,
        caps: CameraCapabilities,
    ): AppFailure? {
        if (controls.aeMode == ExposureMode.MANUAL && !caps.supportsManualExposure) {
            return AppFailure(
                "MANUAL_AE_UNSUPPORTED",
                "Camera ${caps.cameraId} does not support manual ISO/shutter control.",
            )
        }
        if (controls.aeMode == ExposureMode.LOCK && !caps.aeLockAvailable) {
            return AppFailure(
                "AE_LOCK_UNSUPPORTED",
                "Camera ${caps.cameraId} does not support AE lock.",
            )
        }
        if (!caps.availableWhiteBalanceModes.contains(controls.awbMode)) {
            return AppFailure(
                "WB_MODE_UNSUPPORTED",
                "White balance mode ${controls.awbMode.label} is not supported on camera ${caps.cameraId}.",
            )
        }
        if ((controls.afMode == FocusMode.MANUAL || controls.afMode == FocusMode.LOCK) &&
            !caps.supportsManualFocus
        ) {
            return AppFailure(
                "MANUAL_FOCUS_UNSUPPORTED",
                "Camera ${caps.cameraId} has fixed focus and does not support manual/locked focus.",
            )
        }
        return null
    }

    private fun normalizeConfigForCamera(
        controls: ManualControls,
        caps: CameraCapabilities,
        seedFromMetered: Boolean,
    ): ManualControls {
        val aeMode = when (controls.aeMode) {
            ExposureMode.MANUAL -> if (caps.supportsManualExposure) ExposureMode.MANUAL else ExposureMode.AUTO
            ExposureMode.LOCK -> if (caps.aeLockAvailable) ExposureMode.LOCK else ExposureMode.AUTO
            ExposureMode.AUTO -> ExposureMode.AUTO
        }

        val evRange = caps.aeCompensationRange
        val clampedEv = if (evRange != null) {
            controls.evCompensationIndex.coerceIn(evRange.first, evRange.last)
        } else {
            0
        }

        val isoRange = caps.isoRange
        val expRange = caps.exposureTimeRangeNs

        val enteringManualAe = seedFromMetered &&
            aeMode == ExposureMode.MANUAL &&
            manualConfig.aeMode != ExposureMode.MANUAL

        val resolvedIso = when {
            isoRange == null -> controls.iso
            enteringManualAe ->
                (controls.iso ?: lastReportedIso ?: ManualControls.DEFAULT_ISO)
                    .coerceIn(isoRange.first, isoRange.last)
            controls.iso != null -> controls.iso.coerceIn(isoRange.first, isoRange.last)
            seedFromMetered && aeMode == ExposureMode.MANUAL ->
                (lastReportedIso ?: ManualControls.DEFAULT_ISO).coerceIn(isoRange.first, isoRange.last)
            else -> null
        }

        val resolvedExposureNs = if (expRange != null) {
            controls.exposureTimeNs.coerceIn(expRange.first, expRange.last)
        } else {
            controls.exposureTimeNs
        }

        val awbMode = if (caps.availableWhiteBalanceModes.contains(controls.awbMode)) {
            controls.awbMode
        } else {
            caps.availableWhiteBalanceModes.firstOrNull() ?: WhiteBalanceMode.AUTO
        }

        val afMode = when (controls.afMode) {
            FocusMode.MANUAL -> if (caps.supportsManualFocus) FocusMode.MANUAL else FocusMode.AUTO
            FocusMode.LOCK -> if (caps.supportsManualFocus) FocusMode.LOCK else FocusMode.AUTO
            FocusMode.AUTO -> FocusMode.AUTO
        }

        val maxFocus = caps.minimumFocusDistance ?: 0f
        val enteringLockedOrManualAf = seedFromMetered &&
            afMode != FocusMode.AUTO &&
            manualConfig.afMode == FocusMode.AUTO
        val resolvedFocus = when {
            maxFocus <= 0f -> 0f
            enteringLockedOrManualAf && afMode == FocusMode.LOCK ->
                (lastReportedFocusDistance ?: controls.focusDistance).coerceIn(0f, maxFocus)
            enteringLockedOrManualAf && controls.focusDistance == 0f ->
                (lastReportedFocusDistance ?: 0f).coerceIn(0f, maxFocus)
            else -> controls.focusDistance.coerceIn(0f, maxFocus)
        }

        return ManualControls(
            aeMode = aeMode,
            evCompensationIndex = clampedEv,
            iso = resolvedIso,
            exposureTimeNs = resolvedExposureNs,
            awbMode = awbMode,
            wbKelvin = controls.wbKelvin.coerceIn(ManualControls.MIN_KELVIN, ManualControls.MAX_KELVIN),
            wbTint = controls.wbTint.coerceIn(-1f, 1f),
            afMode = afMode,
            focusDistance = resolvedFocus,
        )
    }

    private fun closeCameraResourcesLocked() {
        cancelZoomAnimationLocked()
        invalidateRequestBuildersLocked()
        activeAfRegion = null
        tapFocusLocked = false
        _isTapFocusLocked.value = false
        try {
            captureSession?.stopRepeating()
        } catch (_: Exception) {
        }
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        invalidateRequestBuildersLocked()

        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null

        try {
            previewSurface?.release()
        } catch (_: Exception) {
        }
        previewSurface = null
        activeSessionPreviewSize = null
    }

    private fun mapAeState(state: Int?): String = when (state) {
        CaptureResult.CONTROL_AE_STATE_CONVERGED -> "CONVERGED"
        CaptureResult.CONTROL_AE_STATE_LOCKED -> "LOCKED"
        CaptureResult.CONTROL_AE_STATE_SEARCHING,
        CaptureResult.CONTROL_AE_STATE_PRECAPTURE -> "SEARCHING"
        CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED -> "FLASH_REQUIRED"
        else -> "INACTIVE"
    }

    private fun mapAwbState(state: Int?): String = when (state) {
        CaptureResult.CONTROL_AWB_STATE_CONVERGED -> "CONVERGED"
        CaptureResult.CONTROL_AWB_STATE_LOCKED -> "LOCKED"
        CaptureResult.CONTROL_AWB_STATE_SEARCHING -> "SEARCHING"
        else -> "INACTIVE"
    }

    private fun emitPerfSnapshotLocked(nowElapsedMs: Long) {
        val sensorStats = sensorTimestampTracker.snapshot()
        val recStats = recordingPipeline?.perfSnapshot()
        val thermalCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            powerManager?.currentThermalStatus ?: -1
        } else {
            -1
        }
        val thermalLabel = DebugPerfMetrics.formatThermalStatus(thermalCode)
        val updated = _perfMetrics.value.copy(
            previewFps = sensorStats.previewFps,
            lastFrameGapMs = sensorStats.lastFrameGapMs,
            maxFrameGapMs = sensorStats.maxFrameGapMs,
            sensorDroppedFrames = sensorStats.droppedFrames,
            expectedFps = sensorStats.expectedFps,
            encoderQueueDepth = recStats?.encoderQueueDepth ?: 0,
            lastMuxerWriteMs = recStats?.lastMuxerWriteMs ?: 0f,
            avgMuxerWriteMs = recStats?.avgMuxerWriteMs ?: 0f,
            maxMuxerWriteMs = recStats?.maxMuxerWriteMs ?: 0f,
            thermalStatusCode = thermalCode,
            thermalStatusLabel = thermalLabel,
        )
        _perfMetrics.value = updated

        if (nowElapsedMs - lastPerfLogElapsedMs >= 2_000L) {
            lastPerfLogElapsedMs = nowElapsedMs
            val activeLabel = activeCameraInfo?.publicCapabilities?.profileFor(preferredVideoProfile)?.label
                ?: preferredVideoProfile.label
            Log.i(
                "LogCamPerf",
                "fps=${"%.1f".format(updated.previewFps)} " +
                    "gapMs=${"%.1f".format(updated.lastFrameGapMs)}/${"%.1f".format(updated.maxFrameGapMs)} " +
                    "drop=${updated.sensorDroppedFrames} " +
                    "encQ=${updated.encoderQueueDepth} " +
                    "muxMs=${"%.2f".format(updated.lastMuxerWriteMs)}/${"%.2f".format(updated.maxMuxerWriteMs)} " +
                    "thermal=$thermalLabel rec=${recordingPipeline != null} " +
                    "mode=$activeLabel log=$logEnabled",
            )
        }
    }

    private fun readCurrentThermalState(): ThermalState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalState.NORMAL
        val status = powerManager?.currentThermalStatus ?: 0
        return ThermalState.fromPowerManagerStatus(status)
    }

    private fun registerThermalListenerIfSupported(): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val pm = powerManager ?: return null
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            onThermalStatusUpdatedLocked(ThermalState.fromPowerManagerStatus(status))
        }
        return try {
            pm.addThermalStatusListener(cameraExecutor, listener)
            listener
        } catch (_: Exception) {
            null
        }
    }

    private fun unregisterThermalListenerIfSupported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener ?: return
        try {
            powerManager?.removeThermalStatusListener(listener)
        } catch (_: Exception) {
        }
    }

    private fun onThermalStatusUpdatedLocked(next: ThermalState) {
        val prev = _thermalState.value
        _thermalState.value = next
        if (disposed) return

        if (next.shouldEmergencyFinalizeRecording &&
            recordingPipeline != null &&
            _recordingStatus.value.phase == RecordingPhase.RECORDING
        ) {
            Log.w(TAG, "Critical thermal state ($next): finalizing active recording safely")
            stopRecordingLocked(
                reopenPreview = active && cameraDevice != null && previewSurface != null,
                failureOverride = AppFailure(
                    code = "THERMAL_CRITICAL",
                    message = "Device reached critical temperature; recording stopped cleanly to protect your clip.",
                ),
            )
            return
        }

        if (!prev.shouldReducePreviewLoad &&
            next.shouldReducePreviewLoad &&
            recordingPipeline == null &&
            active &&
            captureSession != null
        ) {
            try {
                applyPreviewRequestLocked(includeEncoder = false, dirtyMask = DIRTY_EXPOSURE)
            } catch (_: Exception) {
            }
        }
    }

    private fun mapAfState(state: Int?): String = when (state) {
        CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
        CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED -> "FOCUSED"
        CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN,
        CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN -> "SCANNING"
        CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED,
        CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> "UNFOCUSED"
        else -> "INACTIVE"
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun applyZoomSettings(
        builder: CaptureRequest.Builder,
        info: InternalCameraInfo,
    ) {
        val caps = info.publicCapabilities
        val hardwareZoom = if (activeDiscreteTeleMode) {
            ZoomHelper.clampZoomRatio(currentZoomRatio / ZoomHelper.ZOOM_2X, caps.zoomRatioRange)
        } else {
            ZoomHelper.clampZoomRatio(currentZoomRatio, caps.zoomRatioRange)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && caps.usesControlZoomRatio) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, hardwareZoom)
        } else {
            val bounds = caps.activeArrayBounds ?: return
            val crop = if (hardwareZoom > ZoomHelper.ZOOM_1X) {
                ZoomHelper.computeZoomCropBounds(bounds, hardwareZoom)
            } else {
                bounds
            }
            builder.set(
                CaptureRequest.SCALER_CROP_REGION,
                Rect(crop.left, crop.top, crop.left + crop.width, crop.top + crop.height),
            )
        }
    }

    private fun startZoomAnimationLocked(target: Float, animate: Boolean) {
        if (!animate) {
            zoomAnimRunnable?.let { cameraHandler.removeCallbacks(it) }
            zoomAnimRunnable = null
            zoomChaseTarget = target
            if (zoomChaseRunnable == null) {
                val runnable = object : Runnable {
                    override fun run() {
                        if (disposed || !active || zoomChaseRunnable !== this) return
                        val nextZoom = ZoomHelper.chaseZoomRatio(currentZoomRatio, zoomChaseTarget)
                        currentZoomRatio = nextZoom
                        _appliedZoomRatio.value = nextZoom
                        try {
                            applyPreviewRequestLocked(
                                includeEncoder = encoderSurface != null,
                                dirtyMask = DIRTY_ZOOM,
                            )
                        } catch (e: Exception) {
                            zoomChaseRunnable = null
                            _failure.value = AppFailure(
                                "APPLY_ZOOM_FAILED",
                                e.message ?: "Failed to update zoom.",
                            )
                            return
                        }
                        if (kotlin.math.abs(zoomChaseTarget - nextZoom) > 0.003f) {
                            cameraHandler.postDelayed(this, ZoomHelper.ANIMATION_FRAME_INTERVAL_MS)
                        } else {
                            zoomChaseRunnable = null
                        }
                    }
                }
                zoomChaseRunnable = runnable
                runnable.run()
            }
            return
        }

        cancelZoomAnimationLocked()
        if (kotlin.math.abs(target - currentZoomRatio) < 0.002f) {
            currentZoomRatio = target
            _appliedZoomRatio.value = target
            try {
                applyPreviewRequestLocked(
                    includeEncoder = encoderSurface != null,
                    dirtyMask = DIRTY_ZOOM,
                )
            } catch (e: Exception) {
                _failure.value = AppFailure(
                    "APPLY_ZOOM_FAILED",
                    e.message ?: "Failed to update zoom.",
                )
            }
            return
        }

        zoomAnimStartRatio = currentZoomRatio
        zoomAnimEndRatio = target
        zoomAnimStartElapsedMs = SystemClock.elapsedRealtime()
        Log.d(
            TAG,
            "zoom transition start=${zoomAnimStartRatio}x target=${zoomAnimEndRatio}x " +
                "controlZoom=${activeCameraInfo?.publicCapabilities?.usesControlZoomRatio}",
        )

        val runnable = object : Runnable {
            override fun run() {
                if (disposed || !active || zoomAnimRunnable !== this) return
                val elapsed = SystemClock.elapsedRealtime() - zoomAnimStartElapsedMs
                val fraction = (elapsed.toFloat() / ZoomHelper.DEFAULT_ANIMATION_DURATION_MS.toFloat())
                    .coerceIn(0f, 1f)
                val nextZoom = ZoomHelper.interpolateZoomRatio(
                    startRatio = zoomAnimStartRatio,
                    targetRatio = zoomAnimEndRatio,
                    fraction = fraction,
                )
                currentZoomRatio = nextZoom
                _appliedZoomRatio.value = nextZoom
                try {
                    applyPreviewRequestLocked(
                        includeEncoder = encoderSurface != null,
                        dirtyMask = DIRTY_ZOOM,
                    )
                } catch (_: Exception) {
                    zoomAnimRunnable = null
                    return
                }
                if (fraction < 1f) {
                    cameraHandler.postDelayed(this, ZoomHelper.ANIMATION_FRAME_INTERVAL_MS)
                } else {
                    currentZoomRatio = zoomAnimEndRatio
                    _appliedZoomRatio.value = zoomAnimEndRatio
                    zoomAnimRunnable = null
                    Log.d(TAG, "zoom transition completed applied=${currentZoomRatio}x")
                }
            }
        }
        zoomAnimRunnable = runnable
        cameraHandler.post(runnable)
    }

    private fun cancelZoomAnimationLocked() {
        zoomAnimRunnable?.let { cameraHandler.removeCallbacks(it) }
        zoomAnimRunnable = null
        zoomChaseRunnable?.let { cameraHandler.removeCallbacks(it) }
        zoomChaseRunnable = null
    }

    private companion object {
        const val TAG = "LogCamEngine"
        const val DIRTY_EXPOSURE = 1
        const val DIRTY_WB = 1 shl 1
        const val DIRTY_FOCUS = 1 shl 2
        const val DIRTY_TONEMAP = 1 shl 3
        const val DIRTY_ZOOM = 1 shl 4
        const val DIRTY_ALL =
            DIRTY_EXPOSURE or DIRTY_WB or DIRTY_FOCUS or DIRTY_TONEMAP or DIRTY_ZOOM
    }
}
