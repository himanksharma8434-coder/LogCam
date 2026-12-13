package com.example.logcam.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.core.content.ContextCompat
import com.example.logcam.curve.LogCurve
import io.flutter.view.TextureRegistry
import java.util.concurrent.Executor

interface CameraCallback {
    fun onSuccess(payload: Map<String, Any?>)
    fun onError(code: String, message: String)
}

data class ManualControlsConfig(
    val aeMode: String = "auto",
    val aeLocked: Boolean = false,
    val iso: Int? = null,
    val exposureTimeNs: Long = DEFAULT_SHUTTER_NS_30FPS,
    val awbMode: String = "auto",
    val awbLocked: Boolean = false,
    val wbKelvin: Int = WhiteBalanceHelper.DEFAULT_KELVIN,
    val afMode: String = "auto",
    val focusDistance: Float = 0f,
) {
    companion object {
        const val DEFAULT_SHUTTER_NS_30FPS: Long = 16_666_667L // 1/60s at 30 fps
        const val DEFAULT_ISO: Int = 400

        fun fromMap(map: Map<String, Any?>?): ManualControlsConfig {
            if (map == null) return ManualControlsConfig()
            return ManualControlsConfig(
                aeMode = (map["aeMode"] as? String) ?: "auto",
                aeLocked = (map["aeLocked"] as? Boolean) ?: false,
                iso = (map["iso"] as? Number)?.toInt(),
                exposureTimeNs = (map["exposureTimeNs"] as? Number)?.toLong() ?: DEFAULT_SHUTTER_NS_30FPS,
                awbMode = (map["awbMode"] as? String) ?: "auto",
                awbLocked = (map["awbLocked"] as? Boolean) ?: false,
                wbKelvin = (map["wbKelvin"] as? Number)?.toInt() ?: WhiteBalanceHelper.DEFAULT_KELVIN,
                afMode = (map["afMode"] as? String) ?: "auto",
                focusDistance = (map["focusDistance"] as? Number)?.toFloat() ?: 0f,
            )
        }
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "aeMode" to aeMode,
        "aeLocked" to aeLocked,
        "iso" to iso,
        "exposureTimeNs" to exposureTimeNs,
        "awbMode" to awbMode,
        "awbLocked" to awbLocked,
        "wbKelvin" to wbKelvin,
        "afMode" to afMode,
        "focusDistance" to focusDistance.toDouble(),
    )
}

/**
 * Owns Camera2 device/session lifecycle and executes all camera calls on a dedicated
 * background HandlerThread while posting results and events back to the main thread.
 */
class CameraController(
    private val context: Context,
    private val textureRegistry: TextureRegistry,
    private val displayRotationProvider: () -> Int,
    private val eventEmitter: (Map<String, Any?>) -> Unit,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cameraThread = HandlerThread("LogCamCameraThread").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val cameraExecutor = Executor { command -> cameraHandler.post(command) }

    // Main-thread owned Flutter texture entry; kept alive across pause/resume until dispose.
    private var textureEntry: TextureRegistry.SurfaceTextureEntry? = null

    // Camera-thread owned state.
    private var discoveredCameras: List<DiscoveredCamera> = emptyList()
    private var activeCameraMeta: DiscoveredCamera? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var active = false
    private var initialized = false
    private var disposed = false
    private var isRecording = false
    private var openGeneration = 0L

    private var requestedFacing = CameraFacing.BACK
    private var logEnabled = true
    private var logStrength = LogCurve.DEFAULT_STRENGTH
    private var manualConfig = ManualControlsConfig()

    // Latest metered CaptureResult values captured on cameraHandler.
    private var lastReportedIso: Int? = null
    private var lastReportedExposureNs: Long? = null
    private var lastReportedFocusDistance: Float? = null
    private var lastColorTransform: ColorSpaceTransform? = null
    private var lastMetadataEmitElapsedMs: Long = 0L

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
            if (colorTransform != null && manualConfig.awbMode != "manual") {
                lastColorTransform = colorTransform
            }

            val now = SystemClock.elapsedRealtime()
            if (now - lastMetadataEmitElapsedMs >= 200L) {
                lastMetadataEmitElapsedMs = now
                val kelvinEstimate = if (manualConfig.awbMode == "manual") {
                    manualConfig.wbKelvin
                } else if (colorGains != null) {
                    WhiteBalanceHelper.estimateKelvinFromGains(
                        colorGains.red,
                        colorGains.greenEven,
                        colorGains.blue,
                    )
                } else {
                    null
                }
                emitEvent(
                    mapOf(
                        "type" to "captureMetadata",
                        "iso" to iso,
                        "exposureTimeNs" to exposureNs,
                        "focusDistance" to focusDist?.toDouble(),
                        "aeState" to mapAeState(result.get(CaptureResult.CONTROL_AE_STATE)),
                        "awbState" to mapAwbState(result.get(CaptureResult.CONTROL_AWB_STATE)),
                        "afState" to mapAfState(result.get(CaptureResult.CONTROL_AF_STATE)),
                        "kelvinEstimate" to kelvinEstimate,
                    )
                )
            }
        }
    }

    fun initialize(
        facingWire: String?,
        logEnabled: Boolean,
        logStrength: Float,
        manualControlsMap: Map<String, Any?>?,
        callback: CameraCallback,
    ) {
        mainHandler.post {
            if (disposed) {
                callback.onError("DISPOSED", "Camera controller has been disposed.")
                return@post
            }
            val entry = textureEntry ?: textureRegistry.createSurfaceTexture().also {
                textureEntry = it
            }
            cameraHandler.post {
                if (disposed) {
                    deliverError(callback, "DISPOSED", "Camera controller has been disposed.")
                    return@post
                }
                this.requestedFacing = CameraFacing.fromWire(facingWire)
                this.logEnabled = logEnabled
                this.logStrength = logStrength.coerceIn(0f, 1f)
                this.manualConfig = ManualControlsConfig.fromMap(manualControlsMap)
                this.initialized = true
                this.active = true
                openSelectedCamera(entry, allowFallbackFacing = true, callback = callback)
            }
        }
    }

    fun switchCamera(facingWire: String?, callback: CameraCallback) {
        mainHandler.post {
            if (disposed) {
                callback.onError("DISPOSED", "Camera controller has been disposed.")
                return@post
            }
            val entry = textureEntry
            if (entry == null) {
                callback.onError("NOT_INITIALIZED", "Initialize preview before switching cameras.")
                return@post
            }
            cameraHandler.post {
                if (isRecording) {
                    deliverError(callback, "RECORDING_LOCKED", "Cannot switch cameras while recording.")
                    return@post
                }
                this.requestedFacing = CameraFacing.fromWire(facingWire)
                this.lastReportedIso = null
                this.lastReportedExposureNs = null
                this.lastReportedFocusDistance = null
                this.lastColorTransform = null
                this.active = true
                openSelectedCamera(entry, allowFallbackFacing = false, callback = callback)
            }
        }
    }

    fun setLogSettings(enabled: Boolean, strength: Float, callback: CameraCallback) {
        cameraHandler.post {
            if (disposed) {
                deliverError(callback, "DISPOSED", "Camera controller has been disposed.")
                return@post
            }
            if (isRecording) {
                deliverError(callback, "RECORDING_LOCKED", "Log curve strength is locked while recording.")
                return@post
            }
            val meta = activeCameraMeta
            if (enabled && meta != null && !meta.supportsToneCurve) {
                deliverError(
                    callback,
                    "TONEMAP_UNSUPPORTED",
                    "Camera ${meta.cameraId} does not support TONEMAP_MODE_CONTRAST_CURVE."
                )
                return@post
            }
            logEnabled = enabled
            logStrength = strength.coerceIn(0f, 1f)
            try {
                applyPreviewRequestLocked()
                deliverSuccess(
                    callback,
                    mapOf(
                        "enabled" to logEnabled,
                        "strength" to logStrength.toDouble(),
                    )
                )
            } catch (e: Exception) {
                deliverError(callback, "APPLY_SETTINGS_FAILED", e.message ?: "Failed to update tone curve.")
            }
        }
    }

    fun setManualControls(controlsMap: Map<String, Any?>, callback: CameraCallback) {
        cameraHandler.post {
            if (disposed) {
                deliverError(callback, "DISPOSED", "Camera controller has been disposed.")
                return@post
            }
            val meta = activeCameraMeta
            if (meta == null) {
                deliverError(callback, "NOT_INITIALIZED", "Camera is not open.")
                return@post
            }

            val requested = ManualControlsConfig.fromMap(controlsMap)
            val validationError = validateManualControls(requested, meta)
            if (validationError != null) {
                deliverError(callback, validationError.first, validationError.second)
                return@post
            }

            val normalized = normalizeConfigForCamera(requested, meta, seedFromMetered = true)
            manualConfig = normalized
            try {
                applyPreviewRequestLocked()
                deliverSuccess(callback, normalized.toMap())
            } catch (e: Exception) {
                deliverError(
                    callback,
                    "APPLY_MANUAL_FAILED",
                    e.message ?: "Failed to apply manual camera controls.",
                )
            }
        }
    }

    fun pausePreview(callback: CameraCallback? = null) {
        cameraHandler.post {
            if (!initialized || disposed) {
                callback?.let { deliverSuccess(it, mapOf("paused" to true)) }
                return@post
            }
            val wasOpen = active || cameraDevice != null || captureSession != null
            active = false
            openGeneration++
            closeCameraResourcesLocked()
            if (wasOpen) {
                emitState("paused")
            }
            callback?.let { deliverSuccess(it, mapOf("paused" to true)) }
        }
    }

    fun resumePreview(callback: CameraCallback? = null) {
        mainHandler.post {
            if (disposed) {
                callback?.let { it.onError("DISPOSED", "Camera controller has been disposed.") }
                return@post
            }
            val entry = textureEntry
            if (!initialized || entry == null) {
                callback?.let { it.onError("NOT_INITIALIZED", "Camera has not been initialized.") }
                return@post
            }
            cameraHandler.post {
                if (disposed || !initialized) {
                    callback?.let { deliverError(it, "NOT_INITIALIZED", "Camera has not been initialized.") }
                    return@post
                }
                if (active && cameraDevice != null && captureSession != null) {
                    val meta = activeCameraMeta
                    if (meta != null) {
                        callback?.let { deliverSuccess(it, buildSessionPayload(entry.id(), meta)) }
                        return@post
                    }
                }
                active = true
                openSelectedCamera(entry, allowFallbackFacing = true, callback = callback)
            }
        }
    }

    fun notifyDisplayRotationChanged() {
        emitEvent(
            mapOf(
                "type" to "displayRotationChanged",
                "displayRotation" to displayRotationProvider(),
            )
        )
    }

    fun dispose() {
        mainHandler.post {
            if (disposed) return@post
            disposed = true
            val entryToRelease = textureEntry
            textureEntry = null
            cameraHandler.post {
                active = false
                initialized = false
                openGeneration++
                closeCameraResourcesLocked()
                emitState("closed")
                mainHandler.post {
                    entryToRelease?.release()
                }
                cameraThread.quitSafely()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSelectedCamera(
        entry: TextureRegistry.SurfaceTextureEntry,
        allowFallbackFacing: Boolean,
        callback: CameraCallback?,
    ) {
        if (!hasCameraPermission()) {
            emitError("PERMISSION_DENIED", "Camera permission is required to open the camera.")
            callback?.let { deliverError(it, "PERMISSION_DENIED", "Camera permission was denied.") }
            return
        }

        closeCameraResourcesLocked()
        val generation = ++openGeneration

        try {
            val cameras = CameraCapabilitiesInspector.discoverMainCameras(cameraManager)
            discoveredCameras = cameras
            if (cameras.isEmpty()) {
                val msg = "No compatible main back or front camera found on this device."
                emitError("CAMERA_UNAVAILABLE", msg)
                callback?.let { deliverError(it, "CAMERA_UNAVAILABLE", msg) }
                return
            }

            val selected = cameras.firstOrNull { it.facing == requestedFacing }
                ?: if (allowFallbackFacing) cameras.first() else null

            if (selected == null) {
                val msg = "Requested ${requestedFacing.wireValue} camera is not available on this device."
                emitError("CAMERA_UNAVAILABLE", msg)
                callback?.let { deliverError(it, "CAMERA_UNAVAILABLE", msg) }
                return
            }

            if (logEnabled && !selected.supportsToneCurve) {
                val msg = "Camera ${selected.cameraId} does not support TONEMAP_MODE_CONTRAST_CURVE."
                emitError("TONEMAP_UNSUPPORTED", msg)
                callback?.let { deliverError(it, "TONEMAP_UNSUPPORTED", msg) }
                return
            }

            activeCameraMeta = selected
            requestedFacing = selected.facing
            manualConfig = normalizeConfigForCamera(manualConfig, selected, seedFromMetered = false)
            emitState("opening")

            val surfaceTexture = entry.surfaceTexture()
            surfaceTexture.setDefaultBufferSize(selected.previewSize.width, selected.previewSize.height)
            val targetSurface = Surface(surfaceTexture).also { previewSurface = it }

            var callbackCompleted = false
            fun completeSuccess(payload: Map<String, Any?>) {
                if (callbackCompleted) return
                callbackCompleted = true
                callback?.let { deliverSuccess(it, payload) }
            }

            fun completeError(code: String, message: String) {
                if (callbackCompleted) return
                callbackCompleted = true
                callback?.let { deliverError(it, code, message) }
            }

            cameraManager.openCamera(
                selected.cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        if (!active || disposed || generation != openGeneration) {
                            device.close()
                            completeError("CAMERA_CANCELLED", "Camera open superseded before preview started.")
                            return
                        }
                        cameraDevice = device
                        createSessionLocked(
                            device = device,
                            meta = selected,
                            targetSurface = targetSurface,
                            generation = generation,
                            onConfigured = {
                                emitState("ready")
                                completeSuccess(buildSessionPayload(entry.id(), selected))
                            },
                            onFailed = { code, message ->
                                emitError(code, message)
                                completeError(code, message)
                            },
                        )
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        val isCurrent = cameraDevice === device || generation == openGeneration
                        device.close()
                        if (isCurrent) {
                            cameraDevice = null
                            captureSession = null
                            previewSurface?.release()
                            previewSurface = null
                            emitState("disconnected")
                            val msg = "Camera ${selected.cameraId} disconnected."
                            emitError("CAMERA_DISCONNECTED", msg)
                            completeError("CAMERA_DISCONNECTED", msg)
                        }
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        val isCurrent = cameraDevice === device || generation == openGeneration
                        device.close()
                        if (isCurrent) {
                            cameraDevice = null
                            captureSession = null
                            previewSurface?.release()
                            previewSurface = null
                            emitState("closed")
                            val msg = "Camera ${selected.cameraId} failed with Camera2 error $error."
                            emitError("CAMERA_ERROR", msg)
                            completeError("CAMERA_ERROR", msg)
                        }
                    }
                },
                cameraHandler,
            )
        } catch (e: CameraAccessException) {
            val msg = "Camera access error: ${e.message ?: e.reason}"
            emitError("CAMERA_ACCESS_ERROR", msg)
            callback?.let { deliverError(it, "CAMERA_ACCESS_ERROR", msg) }
        } catch (e: SecurityException) {
            val msg = "Camera permission error: ${e.message}"
            emitError("PERMISSION_DENIED", msg)
            callback?.let { deliverError(it, "PERMISSION_DENIED", msg) }
        } catch (e: Exception) {
            val msg = e.message ?: "Unexpected error opening camera."
            emitError("CAMERA_OPEN_FAILED", msg)
            callback?.let { deliverError(it, "CAMERA_OPEN_FAILED", msg) }
        }
    }

    private fun createSessionLocked(
        device: CameraDevice,
        meta: DiscoveredCamera,
        targetSurface: Surface,
        generation: Long,
        onConfigured: () -> Unit,
        onFailed: (String, String) -> Unit,
    ) {
        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!active || disposed || cameraDevice !== device || generation != openGeneration) {
                    try {
                        session.close()
                    } catch (_: Exception) {
                    }
                    onFailed("CAMERA_CANCELLED", "Session closed before becoming active.")
                    return
                }
                captureSession = session
                try {
                    applyPreviewRequestLocked()
                    onConfigured()
                } catch (e: Exception) {
                    onFailed("SESSION_CONFIG_FAILED", e.message ?: "Failed to start repeating request.")
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                onFailed(
                    "SESSION_CONFIG_FAILED",
                    "Camera capture session configuration failed for ${meta.previewSize.width}x${meta.previewSize.height}."
                )
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val config = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(targetSurface)),
                    cameraExecutor,
                    stateCallback,
                )
                device.createCaptureSession(config)
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(listOf(targetSurface), stateCallback, cameraHandler)
            }
        } catch (e: Exception) {
            onFailed("SESSION_CONFIG_FAILED", e.message ?: "Failed to create capture session.")
        }
    }

    private fun applyPreviewRequestLocked() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val targetSurface = previewSurface ?: return
        val meta = activeCameraMeta ?: return

        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(targetSurface)
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)

            if (meta.supportsEdgeOff) {
                set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
            }
            if (meta.supportsNoiseReductionOff) {
                set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
            }
            if (meta.supportsVideoStabilizationOff) {
                set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
                )
            }

            applyExposureSettings(this, meta)
            applyWhiteBalanceSettings(this, meta)
            applyFocusSettings(this, meta)
            applyToneCurveSettings(this, meta)
        }

        session.setRepeatingRequest(builder.build(), captureCallback, cameraHandler)
    }

    private fun applyExposureSettings(builder: CaptureRequest.Builder, meta: DiscoveredCamera) {
        if (manualConfig.aeMode == "manual" && meta.availableAeModes.contains("manual")) {
            val isoRange = meta.isoRange!!
            val expRange = meta.exposureTimeRangeNs!!
            val targetIso = (manualConfig.iso ?: lastReportedIso ?: ManualControlsConfig.DEFAULT_ISO)
                .coerceIn(isoRange.first, isoRange.second)
            val targetExp = manualConfig.exposureTimeNs.coerceIn(expRange.first, expRange.second)
            val baseFrameNs = 1_000_000_000L / 30L
            val maxFrameNs = meta.maxFrameDurationNs ?: Long.MAX_VALUE
            val frameDurationNs = maxOf(baseFrameNs, targetExp).coerceAtMost(maxFrameNs)

            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            if (meta.aeLockAvailable) {
                builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            }
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, targetIso)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, targetExp)
            builder.set(CaptureRequest.SENSOR_FRAME_DURATION, frameDurationNs)
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            if (meta.aeLockAvailable) {
                builder.set(CaptureRequest.CONTROL_AE_LOCK, manualConfig.aeLocked)
            }
            meta.previewFpsRange?.let {
                builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it)
            }
        }
    }

    private fun applyWhiteBalanceSettings(builder: CaptureRequest.Builder, meta: DiscoveredCamera) {
        if (manualConfig.awbMode == "manual" && meta.availableAwbModes.contains("manual")) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            if (meta.awbLockAvailable) {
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
                    calibration = meta.wbCalibration,
                ).toRggbChannelVector(),
            )
            lastColorTransform?.let {
                builder.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, it)
            }
            return
        }

        val awbConstant = when (manualConfig.awbMode) {
            "daylight" -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
            "cloudy" -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            "shade" -> CameraMetadata.CONTROL_AWB_MODE_SHADE
            "incandescent" -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
            "fluorescent" -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
            "warmFluorescent" -> CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT
            "twilight" -> CameraMetadata.CONTROL_AWB_MODE_TWILIGHT
            else -> CameraMetadata.CONTROL_AWB_MODE_AUTO
        }
        builder.set(CaptureRequest.CONTROL_AWB_MODE, awbConstant)
        if (meta.awbLockAvailable) {
            val shouldLock = manualConfig.awbMode == "auto" && manualConfig.awbLocked
            builder.set(CaptureRequest.CONTROL_AWB_LOCK, shouldLock)
        }
        meta.preferredStandardColorCorrectionMode?.let {
            builder.set(CaptureRequest.COLOR_CORRECTION_MODE, it)
        }
    }

    private fun applyFocusSettings(builder: CaptureRequest.Builder, meta: DiscoveredCamera) {
        if (meta.availableAfModes.isEmpty()) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            return
        }
        if (manualConfig.afMode == "manual" && meta.availableAfModes.contains("manual")) {
            val maxDist = meta.minimumFocusDistance ?: 0f
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            builder.set(
                CaptureRequest.LENS_FOCUS_DISTANCE,
                manualConfig.focusDistance.coerceIn(0f, maxDist),
            )
        } else {
            val autoMode = meta.preferredAutoAfMode ?: CameraMetadata.CONTROL_AF_MODE_OFF
            builder.set(CaptureRequest.CONTROL_AF_MODE, autoMode)
        }
    }

    private fun applyToneCurveSettings(builder: CaptureRequest.Builder, meta: DiscoveredCamera) {
        if (logEnabled) {
            if (!meta.supportsToneCurve) {
                throw IllegalStateException(
                    "Camera ${meta.cameraId} does not support TONEMAP_MODE_CONTRAST_CURVE."
                )
            }
            builder.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
            builder.set(
                CaptureRequest.TONEMAP_CURVE,
                LogCurve.toTonemapCurve(logStrength, meta.maxCurvePoints),
            )
        } else {
            val standardMode = when {
                meta.availableToneMapModes.contains(CameraMetadata.TONEMAP_MODE_HIGH_QUALITY) ->
                    CameraMetadata.TONEMAP_MODE_HIGH_QUALITY
                meta.availableToneMapModes.contains(CameraMetadata.TONEMAP_MODE_FAST) ->
                    CameraMetadata.TONEMAP_MODE_FAST
                else -> null
            }
            if (standardMode != null) {
                builder.set(CaptureRequest.TONEMAP_MODE, standardMode)
            }
        }
    }

    private fun validateManualControls(
        config: ManualControlsConfig,
        meta: DiscoveredCamera,
    ): Pair<String, String>? {
        if (config.aeMode == "manual" && !meta.availableAeModes.contains("manual")) {
            return "MANUAL_AE_UNSUPPORTED" to
                "Camera ${meta.cameraId} does not support manual ISO/shutter control."
        }
        if (config.aeMode == "auto" && config.aeLocked && !meta.aeLockAvailable) {
            return "AE_LOCK_UNSUPPORTED" to
                "Camera ${meta.cameraId} does not support AE lock."
        }
        if (!meta.availableAwbModes.contains(config.awbMode)) {
            return "WB_MODE_UNSUPPORTED" to
                "White balance mode '${config.awbMode}' is not supported on camera ${meta.cameraId}."
        }
        if (config.awbMode == "auto" && config.awbLocked && !meta.awbLockAvailable) {
            return "AWB_LOCK_UNSUPPORTED" to
                "Camera ${meta.cameraId} does not support AWB lock."
        }
        if (config.afMode == "manual" && !meta.availableAfModes.contains("manual")) {
            return "MANUAL_FOCUS_UNSUPPORTED" to
                "Camera ${meta.cameraId} has fixed focus and does not support manual focus."
        }
        return null
    }

    private fun normalizeConfigForCamera(
        config: ManualControlsConfig,
        meta: DiscoveredCamera,
        seedFromMetered: Boolean,
    ): ManualControlsConfig {
        val aeMode = if (meta.availableAeModes.contains(config.aeMode)) config.aeMode else "auto"
        val isoRange = meta.isoRange
        val expRange = meta.exposureTimeRangeNs

        val resolvedIso = when {
            isoRange == null -> config.iso
            config.iso != null -> config.iso.coerceIn(isoRange.first, isoRange.second)
            seedFromMetered && aeMode == "manual" ->
                (lastReportedIso ?: ManualControlsConfig.DEFAULT_ISO).coerceIn(isoRange.first, isoRange.second)
            else -> null
        }

        val resolvedExposureNs = if (expRange != null) {
            config.exposureTimeNs.coerceIn(expRange.first, expRange.second)
        } else {
            config.exposureTimeNs
        }

        val awbMode = if (meta.availableAwbModes.contains(config.awbMode)) config.awbMode else "auto"
        val afMode = if (meta.availableAfModes.contains(config.afMode)) config.afMode else "auto"
        val maxFocus = meta.minimumFocusDistance ?: 0f
        val resolvedFocus = when {
            maxFocus <= 0f -> 0f
            seedFromMetered && afMode == "manual" && manualConfig.afMode != "manual" && config.focusDistance == 0f ->
                (lastReportedFocusDistance ?: 0f).coerceIn(0f, maxFocus)
            else -> config.focusDistance.coerceIn(0f, maxFocus)
        }

        return ManualControlsConfig(
            aeMode = aeMode,
            aeLocked = aeMode == "auto" && meta.aeLockAvailable && config.aeLocked,
            iso = resolvedIso,
            exposureTimeNs = resolvedExposureNs,
            awbMode = awbMode,
            awbLocked = awbMode == "auto" && meta.awbLockAvailable && config.awbLocked,
            wbKelvin = config.wbKelvin.coerceIn(WhiteBalanceHelper.MIN_KELVIN, WhiteBalanceHelper.MAX_KELVIN),
            afMode = afMode,
            focusDistance = resolvedFocus,
        )
    }

    private fun closeCameraResourcesLocked() {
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
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null

        try {
            previewSurface?.release()
        } catch (_: Exception) {
        }
        previewSurface = null
    }

    private fun buildSessionPayload(textureId: Long, selected: DiscoveredCamera): Map<String, Any?> = mapOf(
        "textureId" to textureId,
        "cameraId" to selected.cameraId,
        "facing" to selected.facing.wireValue,
        "previewWidth" to selected.previewSize.width,
        "previewHeight" to selected.previewSize.height,
        "sensorOrientation" to selected.sensorOrientation,
        "displayRotation" to displayRotationProvider(),
        "logEnabled" to logEnabled,
        "logStrength" to logStrength.toDouble(),
        "isRecording" to isRecording,
        "manualControls" to manualConfig.toMap(),
        "availableCameras" to discoveredCameras.map { it.toMap() },
    )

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
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun emitState(state: String) {
        emitEvent(
            mapOf(
                "type" to "cameraState",
                "state" to state,
            )
        )
    }

    private fun emitError(code: String, message: String) {
        emitEvent(
            mapOf(
                "type" to "error",
                "code" to code,
                "message" to message,
            )
        )
    }

    private fun emitEvent(event: Map<String, Any?>) {
        mainHandler.post {
            if (!disposed) {
                eventEmitter(event)
            }
        }
    }

    private fun deliverSuccess(callback: CameraCallback, payload: Map<String, Any?>) {
        mainHandler.post { callback.onSuccess(payload) }
    }

    private fun deliverError(callback: CameraCallback, code: String, message: String) {
        mainHandler.post { callback.onError(code, message) }
    }
}
