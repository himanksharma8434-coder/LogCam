package com.example.logcam.presentation.viewmodel

import android.graphics.SurfaceTexture
import android.util.Size
import com.example.logcam.core.error.AppFailure
import com.example.logcam.core.error.FailureFallbackAction
import com.example.logcam.domain.model.ActiveArrayBounds
import com.example.logcam.domain.model.AudioEncoderCapability
import com.example.logcam.domain.model.CameraCapabilities
import com.example.logcam.domain.model.CameraFacing
import com.example.logcam.domain.model.CameraLifecycleState
import com.example.logcam.domain.model.CameraSettings
import com.example.logcam.domain.model.CaptureTelemetry
import com.example.logcam.domain.model.DebugPerfMetrics
import com.example.logcam.domain.model.ExposureMode
import com.example.logcam.domain.model.FocusMode
import com.example.logcam.domain.model.ManualControls
import com.example.logcam.domain.model.RecordingAspectRatio
import com.example.logcam.domain.model.RecordingPhase
import com.example.logcam.domain.model.RecordingStatus
import com.example.logcam.domain.model.ThermalState
import com.example.logcam.domain.model.VideoCodec
import com.example.logcam.domain.model.VideoProfileCapability
import com.example.logcam.domain.model.VideoProfileKey
import com.example.logcam.domain.model.WhiteBalanceMode
import com.example.logcam.domain.repository.CameraRepository
import com.example.logcam.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CameraViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeCameraRepository : CameraRepository {
        override val lifecycleState = MutableStateFlow(CameraLifecycleState.READY)
        override val availableCameras = MutableStateFlow<List<CameraCapabilities>>(emptyList())
        override val activeCapabilities = MutableStateFlow<CameraCapabilities?>(null)
        override val telemetry = MutableStateFlow(
            CaptureTelemetry(
                iso = 640,
                exposureTimeNs = 8_333_333L,
                focusDistance = 2.0f,
                kelvinEstimate = 4800,
            ),
        )
        override val failure = MutableStateFlow<AppFailure?>(null)
        override val appliedManualControls = MutableStateFlow(ManualControls())
        override val recordingStatus = MutableStateFlow(RecordingStatus())
        override val appliedZoomRatio = MutableStateFlow(1.0f)
        override val usingOpticalTelephotoLens = MutableStateFlow(false)
        override val effectiveLogEnabled = MutableStateFlow(true)
        override val isTapFocusLocked = MutableStateFlow(false)
        override val perfMetrics = MutableStateFlow(DebugPerfMetrics())
        override val thermalState = MutableStateFlow(ThermalState.NORMAL)

        var lastLogEnabled: Boolean = true
        var lastLogStrength: Float = 0.5f
        var lastCompatFallback: Boolean = false
        var lastZoomRatio: Float = 1.0f
        var lastZoomAnimated: Boolean = true
        var lastManualControls: ManualControls = ManualControls()
        var startRecordingCount = 0
        var lastAllowCompatRetry: Boolean = false
        var stopRecordingCount = 0
        var tapToFocusCalls = 0
        var clearTapLockCalls = 0
        var lastVideoProfile: VideoProfileKey? = null

        override fun attachSurfaceAndOpen(surfaceTexture: SurfaceTexture, settings: CameraSettings) {}
        override fun detachSurface() {}
        override fun switchCamera(facing: CameraFacing) {}

        override fun updateLogSettings(enabled: Boolean, strength: Float) {
            lastLogEnabled = enabled
            lastLogStrength = strength
            effectiveLogEnabled.value = enabled
        }

        override fun updateCompatibilityFallback(enabled: Boolean) {
            lastCompatFallback = enabled
        }

        override fun setZoomRatio(zoomRatio: Float, animate: Boolean) {
            lastZoomRatio = zoomRatio
            lastZoomAnimated = animate
            appliedZoomRatio.value = zoomRatio
        }

        override fun updateManualControls(controls: ManualControls) {
            lastManualControls = controls
            appliedManualControls.value = controls
        }

        override fun triggerTapToFocus(normX: Float, normY: Float, displayRotationDegrees: Int) {
            tapToFocusCalls++
            isTapFocusLocked.value = true
        }

        override fun clearTapToFocusLock() {
            clearTapLockCalls++
            isTapFocusLocked.value = false
        }

        override fun updateVideoProfile(profile: VideoProfileKey) {
            lastVideoProfile = profile
        }

        override fun startRecording(displayRotationDegrees: Int, allowCompatibilityRetry: Boolean) {
            startRecordingCount++
            lastAllowCompatRetry = allowCompatibilityRetry
            recordingStatus.value = RecordingStatus(phase = RecordingPhase.RECORDING)
        }

        override fun stopRecording() {
            stopRecordingCount++
            recordingStatus.value = RecordingStatus(
                phase = RecordingPhase.IDLE,
                lastSavedDisplayName = "LogCam_test.mp4",
            )
        }

        override fun clearFailure() {
            failure.value = null
        }

        override fun pause() {}
        override fun resume(settings: CameraSettings) {}
        override fun release() {}
    }

    private class FakeSettingsRepository : SettingsRepository {
        var stored = CameraSettings()
        override fun load(): CameraSettings = stored
        override fun save(settings: CameraSettings) {
            stored = settings
        }
    }

    private val backCaps = CameraCapabilities(
        cameraId = "0",
        facing = CameraFacing.BACK,
        hardwareLevel = "LEVEL_3",
        previewSize = Size(1920, 1080),
        sensorOrientation = 90,
        timestampSourceRealtime = true,
        activeArrayBounds = ActiveArrayBounds(0, 0, 4000, 3000),
        maxAfRegions = 1,
        supportsToneCurve = true,
        maxCurvePoints = 101,
        supportsEdgeOff = true,
        supportsNoiseReductionOff = true,
        supportsVideoStabilizationOff = true,
        supportsManualSensor = true,
        supportsManualPostProcessing = true,
        supportsManualExposure = true,
        aeLockAvailable = true,
        aeCompensationRange = -12..12,
        aeCompensationStepEv = 1f / 6f,
        isoRange = 100..16000,
        exposureTimeRangeNs = 100_000L..32_000_000_000L,
        maxFrameDurationNs = 32_000_000_000L,
        availableWhiteBalanceModes = listOf(
            WhiteBalanceMode.AUTO,
            WhiteBalanceMode.LOCK,
            WhiteBalanceMode.DAYLIGHT,
            WhiteBalanceMode.MANUAL,
        ),
        awbLockAvailable = true,
        supportsManualFocus = true,
        minimumFocusDistance = 10.0f,
        focalLengthMm = 5.56f,
        zoomRatioRange = 1.0f..10.0f,
        usesControlZoomRatio = true,
        supportedVideoProfiles = listOf(
            VideoProfileCapability(
                width = 3840,
                height = 2160,
                fps = 30,
                targetBitrateBps = 90_000_000,
                minBitrateBps = 1_000_000,
                maxBitrateBps = 100_000_000,
                encoderName = "c2.mtk.hevc.encoder",
                supportsMainProfile8Bit = true,
                supportsVbrBitrateMode = true,
            ),
            VideoProfileCapability(
                width = 1920,
                height = 1080,
                fps = 30,
                targetBitrateBps = 45_000_000,
                minBitrateBps = 1_000_000,
                maxBitrateBps = 100_000_000,
                encoderName = "c2.mtk.hevc.encoder",
                supportsMainProfile8Bit = true,
                supportsVbrBitrateMode = true,
            ),
        ),
        audioCapability = AudioEncoderCapability(
            encoderName = "c2.android.aac.encoder",
            sampleRateHz = 48_000,
            targetBitrateBps = 192_000,
            minBitrateBps = 8_000,
            maxBitrateBps = 320_000,
            maxInputChannelCount = 2,
        ),
    )

    private val fixedFrontCaps = backCaps.copy(
        cameraId = "1",
        facing = CameraFacing.FRONT,
        supportsManualFocus = false,
        minimumFocusDistance = null,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun switchingAutoToManualExposureSeedsBothMeteredIsoAndShutterWithoutBrightnessJump() = runTest {
        val repo = FakeCameraRepository().apply {
            activeCapabilities.value = backCaps
        }
        val vm = CameraViewModel(repo, FakeSettingsRepository())
        advanceUntilIdle()

        vm.setExposureMode(ExposureMode.MANUAL)
        advanceUntilIdle()

        val applied = vm.uiState.value.settings.manualControls
        assertEquals(ExposureMode.MANUAL, applied.aeMode)
        assertEquals(640, applied.iso)
        assertEquals(8_333_333L, applied.exposureTimeNs)

        vm.setManualIso(800)
        vm.setManualShutterNs(16_666_667L)
        advanceUntilIdle()
        assertEquals(800, vm.uiState.value.settings.manualControls.iso)
        assertEquals(16_666_667L, vm.uiState.value.settings.manualControls.exposureTimeNs)

        vm.setExposureMode(ExposureMode.AUTO)
        advanceUntilIdle()
        assertEquals(ExposureMode.AUTO, vm.uiState.value.settings.manualControls.aeMode)
    }

    @Test
    fun manualExposureAndFocusHoldCleanlyWhileRecording() = runTest {
        val repo = FakeCameraRepository().apply {
            activeCapabilities.value = backCaps
        }
        val vm = CameraViewModel(repo, FakeSettingsRepository())
        vm.onPermissionsUpdated(PermissionState.GRANTED, PermissionState.GRANTED)
        advanceUntilIdle()

        vm.toggleRecording {}
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isRecording)

        vm.setExposureMode(ExposureMode.MANUAL)
        vm.setManualIso(800)
        vm.setManualShutterNs(10_000_000L)
        vm.setFocusMode(FocusMode.MANUAL)
        vm.setManualFocusDistance(2.5f)
        advanceUntilIdle()

        val applied = vm.uiState.value.settings.manualControls
        assertEquals(ExposureMode.MANUAL, applied.aeMode)
        assertEquals(800, applied.iso)
        assertEquals(10_000_000L, applied.exposureTimeNs)
        assertEquals(FocusMode.MANUAL, applied.afMode)
        assertEquals(2.5f, applied.focusDistance, 1e-4f)
    }

    @Test
    fun tapToFocusOnlyFiresInAutoModeAndFixedFocusHidesFocusDial() = runTest {
        val repo = FakeCameraRepository().apply {
            activeCapabilities.value = backCaps
        }
        val vm = CameraViewModel(repo, FakeSettingsRepository())
        advanceUntilIdle()

        vm.onTapToFocus(0.5f, 0.5f)
        assertEquals(1, repo.tapToFocusCalls)
        assertNotNull(vm.uiState.value.tapFocusNormalized)
        assertTrue(vm.uiState.value.isTapFocusLocked)

        vm.clearTapFocusLock()
        advanceUntilIdle()
        assertEquals(1, repo.clearTapLockCalls)
        assertFalse(vm.uiState.value.isTapFocusLocked)
        assertNull(vm.uiState.value.tapFocusNormalized)

        vm.onTapToFocus(0.4f, 0.4f)
        assertEquals(2, repo.tapToFocusCalls)
        assertTrue(vm.uiState.value.isTapFocusLocked)

        vm.setFocusMode(FocusMode.MANUAL)
        vm.onTapToFocus(0.3f, 0.3f)
        assertEquals(2, repo.tapToFocusCalls)
        assertFalse(vm.uiState.value.isTapFocusLocked)
        assertNull(vm.uiState.value.tapFocusNormalized)

        vm.setManualFocusDistance(0.0f)
        assertEquals(0.0f, vm.uiState.value.settings.manualControls.focusDistance, 1e-4f)
        vm.setManualFocusDistance(5.0f)
        assertEquals(5.0f, vm.uiState.value.settings.manualControls.focusDistance, 1e-4f)

        vm.toggleDial(ActiveControlDial.FOCUS)
        assertEquals(ActiveControlDial.FOCUS, vm.uiState.value.activeDial)

        repo.activeCapabilities.value = fixedFrontCaps
        advanceUntilIdle()
        assertEquals(ActiveControlDial.NONE, vm.uiState.value.activeDial)
        assertNull(vm.uiState.value.tapFocusNormalized)
    }

    @Test
    fun zoomPresetsSwitchBetween1xAnd2xSmoothlyAndResetOnCameraSwitch() = runTest {
        val repo = FakeCameraRepository().apply {
            availableCameras.value = listOf(backCaps, fixedFrontCaps)
            activeCapabilities.value = backCaps
        }
        val storage = FakeSettingsRepository()
        val vm = CameraViewModel(repo, storage)
        vm.onPermissionsUpdated(PermissionState.GRANTED, PermissionState.GRANTED)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.supportsZoom2x)
        assertFalse(vm.uiState.value.isZoom2xSelected)

        vm.setZoomPreset(2.0f)
        advanceUntilIdle()
        assertEquals(2.0f, repo.lastZoomRatio, 1e-4f)
        assertTrue(repo.lastZoomAnimated)
        assertTrue(vm.uiState.value.isZoom2xSelected)
        assertEquals(2.0f, vm.uiState.value.appliedZoomRatio, 1e-4f)
        assertEquals(2.0f, storage.stored.zoomRatio, 1e-4f)

        // Works while actively recording as well.
        vm.toggleRecording {}
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isRecording)
        vm.setZoomPreset(1.0f)
        advanceUntilIdle()
        assertEquals(1.0f, repo.lastZoomRatio, 1e-4f)
        assertFalse(vm.uiState.value.isZoom2xSelected)
        vm.toggleRecording {}
        advanceUntilIdle()

        // Switching camera resets zoom back to 1.0x.
        vm.setZoomPreset(2.0f)
        advanceUntilIdle()
        vm.switchCamera()
        advanceUntilIdle()
        assertEquals(1.0f, vm.uiState.value.settings.zoomRatio, 1e-4f)
        assertEquals(1.0f, vm.uiState.value.appliedZoomRatio, 1e-4f)
    }

    @Test
    fun manualZoomScalesUpTo6xRespectingDeviceCapAndWorksWithPinch() = runTest {
        val repo = FakeCameraRepository().apply {
            activeCapabilities.value = backCaps // maxZoomRatio = 10.0f -> manual cap = 6.0f
        }
        val storage = FakeSettingsRepository()
        val vm = CameraViewModel(repo, storage)
        vm.onPermissionsUpdated(PermissionState.GRANTED, PermissionState.GRANTED)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.supportsManualZoom)
        assertEquals(6.0f, backCaps.maxManualZoomRatio, 1e-4f)

        vm.setManualZoomRatio(4.25f)
        advanceUntilIdle()
        assertEquals(4.25f, repo.lastZoomRatio, 1e-4f)
        assertFalse(repo.lastZoomAnimated)
        assertEquals(4.25f, vm.uiState.value.appliedZoomRatio, 1e-4f)

        // Pinch zoom clamps cleanly at 6.0x cap even if sensor max is 10.0x.
        vm.onPinchZoomBy(2.0f)
        advanceUntilIdle()
        assertEquals(6.0f, repo.lastZoomRatio, 1e-4f)
        assertFalse(repo.lastZoomAnimated)
        assertEquals(6.0f, storage.stored.zoomRatio, 1e-4f)

        // Quick preset back to 3x uses smooth animation.
        vm.setZoomPreset(3.0f)
        advanceUntilIdle()
        assertEquals(3.0f, repo.lastZoomRatio, 1e-4f)
        assertTrue(repo.lastZoomAnimated)

        // Device capped below 6x (e.g. 4.0x) limits manual zoom dynamically.
        val cappedCaps = backCaps.copy(cameraId = "2", zoomRatioRange = 1.0f..4.0f)
        repo.activeCapabilities.value = cappedCaps
        advanceUntilIdle()
        vm.setManualZoomRatio(6.0f)
        advanceUntilIdle()
        assertEquals(4.0f, repo.lastZoomRatio, 1e-4f)
    }

    @Test
    fun compatibilityFallbackIsOptInAndProvidesExplicitRecoveryActions() = runTest {
        val h264OnlyCaps = backCaps.copy(
            cameraId = "3",
            supportsToneCurve = false,
            supportedVideoProfiles = listOf(
                VideoProfileCapability(
                    width = 1920,
                    height = 1080,
                    fps = 30,
                    targetBitrateBps = 45_000_000,
                    minBitrateBps = 1_000_000,
                    maxBitrateBps = 50_000_000,
                    encoderName = "c2.android.avc.encoder",
                    supportsMainProfile8Bit = true,
                    supportsVbrBitrateMode = true,
                    codec = VideoCodec.H264,
                ),
            ),
        )
        val repo = FakeCameraRepository().apply {
            activeCapabilities.value = h264OnlyCaps
        }
        val storage = FakeSettingsRepository()
        val vm = CameraViewModel(repo, storage)
        vm.onPermissionsUpdated(PermissionState.GRANTED, PermissionState.GRANTED)
        advanceUntilIdle()

        // Strict default: preferred 4K30 HEVC is NOT silently downgraded to 1080p30 H.264.
        assertFalse(vm.uiState.value.settings.allowCompatibilityFallback)
        assertFalse(vm.uiState.value.isExactProfileSupported)
        assertNull(vm.uiState.value.activeVideoProfile)

        // Explicit fallback action switches profile and starts recording cleanly.
        repo.failure.value = AppFailure(
            code = "VIDEO_PROFILE_UNSUPPORTED",
            message = "4K30 is unsupported",
            fallbackAction = FailureFallbackAction.SWITCH_VIDEO_PROFILE,
            fallbackActionLabel = "Switch to 1080p30 H264",
        )
        advanceUntilIdle()
        vm.applyFailureFallbackAction()
        advanceUntilIdle()

        assertEquals(VideoProfileKey(1920, 1080, 30, VideoCodec.H264), vm.uiState.value.settings.preferredVideoProfile)
        assertEquals(1, repo.startRecordingCount)

        // Strict codec retry action performs one-shot compatibility retry.
        repo.failure.value = AppFailure(
            code = "RECORD_CODEC_STRICT_FAILED",
            message = "Strict codec rejected",
            fallbackAction = FailureFallbackAction.RETRY_RELAXED_CODEC,
            fallbackActionLabel = "Retry Compat Encoding",
        )
        advanceUntilIdle()
        vm.applyFailureFallbackAction()
        advanceUntilIdle()
        assertTrue(repo.lastAllowCompatRetry)

        // Stop fake recording before changing format compatibility settings.
        vm.toggleRecording {}
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isRecording)

        // Explicit user opt-in enables automatic fallback when preferred profile is unsupported.
        vm.selectVideoProfile(VideoProfileKey(1920, 1080, 30, VideoCodec.H264))
        vm.setAllowCompatibilityFallback(true)
        advanceUntilIdle()
        assertTrue(repo.lastCompatFallback)
        assertTrue(storage.stored.allowCompatibilityFallback)
        assertNotNull(vm.uiState.value.activeVideoProfile)
    }

    @Test
    fun zoomWheelOpensClosesScrubsAndRespectsDialAndCameraSwitches() = runTest {
        val repo = FakeCameraRepository().apply {
            availableCameras.value = listOf(backCaps, fixedFrontCaps)
            activeCapabilities.value = backCaps
        }
        val storage = FakeSettingsRepository()
        val vm = CameraViewModel(repo, storage)
        vm.onPermissionsUpdated(PermissionState.GRANTED, PermissionState.GRANTED)
        advanceUntilIdle()

        // Opening another dial closes itself cleanly when zoom wheel opens.
        vm.toggleDial(ActiveControlDial.EXPOSURE)
        assertEquals(ActiveControlDial.EXPOSURE, vm.uiState.value.activeDial)

        vm.openZoomWheel()
        assertTrue(vm.uiState.value.isZoomWheelOpen)
        assertEquals(ActiveControlDial.NONE, vm.uiState.value.activeDial)

        // Vertical drag scrubbing updates zoom immediately without animation lag.
        vm.scrubZoomWheelBy(dragDeltaPx = -100f, wheelSpanPx = 200f)
        advanceUntilIdle()
        assertEquals(kotlin.math.sqrt(6.0f), repo.lastZoomRatio, 1e-4f)
        assertFalse(repo.lastZoomAnimated)
        assertEquals(kotlin.math.sqrt(6.0f), storage.stored.zoomRatio, 1e-4f)

        // Opening a bottom dial closes the zoom wheel.
        vm.toggleDial(ActiveControlDial.ZOOM)
        assertEquals(ActiveControlDial.ZOOM, vm.uiState.value.activeDial)
        assertFalse(vm.uiState.value.isZoomWheelOpen)

        // Re-opening wheel then closing it or switching camera dismisses it cleanly.
        vm.openZoomWheel()
        assertTrue(vm.uiState.value.isZoomWheelOpen)
        vm.closeZoomWheel()
        assertFalse(vm.uiState.value.isZoomWheelOpen)

        vm.openZoomWheel()
        assertTrue(vm.uiState.value.isZoomWheelOpen)
        vm.switchCamera()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isZoomWheelOpen)
        assertEquals(1.0f, vm.uiState.value.settings.zoomRatio, 1e-4f)
    }

    @Test
    fun hudHideToggleHidesOverlaysAndClosesOpenDialsAndZoomWheel() = runTest {
        val repo = FakeCameraRepository().apply {
            availableCameras.value = listOf(backCaps, fixedFrontCaps)
            activeCapabilities.value = backCaps
        }
        val storage = FakeSettingsRepository()
        val vm = CameraViewModel(repo, storage)
        vm.onPermissionsUpdated(PermissionState.GRANTED, PermissionState.GRANTED)
        advanceUntilIdle()

        vm.toggleDial(ActiveControlDial.EXPOSURE)
        assertEquals(ActiveControlDial.EXPOSURE, vm.uiState.value.activeDial)

        vm.toggleHudHidden()
        assertTrue(vm.uiState.value.isHudHidden)
        assertEquals(ActiveControlDial.NONE, vm.uiState.value.activeDial)
        assertFalse(vm.uiState.value.isZoomWheelOpen)

        vm.showHud()
        assertFalse(vm.uiState.value.isHudHidden)

        vm.openZoomWheel()
        assertTrue(vm.uiState.value.isZoomWheelOpen)
        vm.toggleHudHidden()
        assertTrue(vm.uiState.value.isHudHidden)
        assertFalse(vm.uiState.value.isZoomWheelOpen)
    }

    @Test
    fun aspectRatioSelectionUpdatesProfileAndStaysLockedWhileRecording() = runTest {
        val multiRatioCaps = backCaps.copy(
            supportedVideoProfiles = backCaps.supportedVideoProfiles + listOf(
                VideoProfileCapability(
                    width = 2320,
                    height = 1044,
                    fps = 30,
                    targetBitrateBps = 50_000_000,
                    minBitrateBps = 1_000_000,
                    maxBitrateBps = 60_000_000,
                    encoderName = "c2.mtk.hevc.encoder",
                    supportsMainProfile8Bit = true,
                    supportsVbrBitrateMode = true,
                    codec = VideoCodec.HEVC,
                ),
                VideoProfileCapability(
                    width = 1920,
                    height = 1440,
                    fps = 30,
                    targetBitrateBps = 55_000_000,
                    minBitrateBps = 1_000_000,
                    maxBitrateBps = 60_000_000,
                    encoderName = "c2.mtk.hevc.encoder",
                    supportsMainProfile8Bit = true,
                    supportsVbrBitrateMode = true,
                    codec = VideoCodec.HEVC,
                ),
                VideoProfileCapability(
                    width = 1440,
                    height = 1440,
                    fps = 30,
                    targetBitrateBps = 45_000_000,
                    minBitrateBps = 1_000_000,
                    maxBitrateBps = 60_000_000,
                    encoderName = "c2.mtk.hevc.encoder",
                    supportsMainProfile8Bit = true,
                    supportsVbrBitrateMode = true,
                    codec = VideoCodec.HEVC,
                ),
            ),
        )
        assertEquals(
            listOf(
                RecordingAspectRatio.RATIO_16_9,
                RecordingAspectRatio.RATIO_FULL,
                RecordingAspectRatio.RATIO_4_3,
                RecordingAspectRatio.RATIO_1_1,
            ),
            multiRatioCaps.supportedAspectRatios,
        )

        val repo = FakeCameraRepository().apply {
            activeCapabilities.value = multiRatioCaps
        }
        val storage = FakeSettingsRepository()
        val vm = CameraViewModel(repo, storage)
        vm.onPermissionsUpdated(PermissionState.GRANTED, PermissionState.GRANTED)
        advanceUntilIdle()

        assertEquals(RecordingAspectRatio.RATIO_16_9, vm.uiState.value.activeAspectRatio)

        vm.selectAspectRatio(RecordingAspectRatio.RATIO_FULL)
        advanceUntilIdle()
        assertEquals(RecordingAspectRatio.RATIO_FULL, vm.uiState.value.activeAspectRatio)
        assertEquals(VideoProfileKey(2320, 1044, 30, VideoCodec.HEVC), repo.lastVideoProfile)
        assertEquals(VideoProfileKey(2320, 1044, 30, VideoCodec.HEVC), storage.stored.preferredVideoProfile)

        vm.selectAspectRatio(RecordingAspectRatio.RATIO_4_3)
        advanceUntilIdle()
        assertEquals(RecordingAspectRatio.RATIO_4_3, vm.uiState.value.activeAspectRatio)
        assertEquals(VideoProfileKey(1920, 1440, 30, VideoCodec.HEVC), repo.lastVideoProfile)

        // Ratio changes are locked while recording.
        vm.toggleRecording {}
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isRecording)
        vm.selectAspectRatio(RecordingAspectRatio.RATIO_1_1)
        advanceUntilIdle()
        assertEquals(RecordingAspectRatio.RATIO_4_3, vm.uiState.value.activeAspectRatio)
    }

    @Test
    fun `debugPerfMetrics merges camera perf updates with UI frame stats`() = runTest {
        val repo = FakeCameraRepository()
        val storage = FakeSettingsRepository()
        val vm = CameraViewModel(repo, storage)
        advanceUntilIdle()

        vm.updateUiFrameStats(
            UiFrameStats(
                lastFrameMs = 12.5f,
                avgFrameMs = 10.2f,
                p95FrameMs = 15.8f,
                slowFramePct = 1.5f,
                totalFrames = 120,
            ),
        )
        assertEquals(12.5f, vm.debugPerfMetrics.value.uiLastFrameMs, 0.001f)
        assertEquals(120, vm.debugPerfMetrics.value.uiTotalFrames)

        repo.perfMetrics.value = DebugPerfMetrics(
            previewFps = 29.9f,
            lastFrameGapMs = 33.4f,
            maxFrameGapMs = 36.1f,
            sensorDroppedFrames = 0,
            expectedFps = 30,
            encoderQueueDepth = 2,
            lastMuxerWriteMs = 1.4f,
            avgMuxerWriteMs = 1.1f,
            maxMuxerWriteMs = 3.2f,
            thermalStatusCode = 1,
            thermalStatusLabel = "LIGHT",
        )
        advanceUntilIdle()

        val merged = vm.debugPerfMetrics.value
        assertEquals(29.9f, merged.previewFps, 0.01f)
        assertEquals("LIGHT", merged.thermalStatusLabel)
        assertEquals(2, merged.encoderQueueDepth)
        assertEquals(10.2f, merged.uiAvgFrameMs, 0.001f)
        assertEquals(15.8f, merged.uiP95FrameMs, 0.001f)
        assertEquals(120, merged.uiTotalFrames)
    }

    @Test
    fun `slider throttling dispatches final release value cleanly and thermal step-down switches to 1080p30`() = runTest {
        val repo = FakeCameraRepository().apply {
            activeCapabilities.value = backCaps
        }
        val storage = FakeSettingsRepository()
        val vm = CameraViewModel(repo, storage)
        advanceUntilIdle()

        // Rapid drag sequence commits latest UI state right away and flushes final value on commitLogStrength.
        vm.setLogStrength(0.2f)
        vm.setLogStrength(0.6f)
        vm.setLogStrength(0.85f)
        assertEquals(0.85f, vm.uiState.value.settings.logStrength, 0.001f)

        vm.commitLogStrength()
        assertEquals(0.85f, repo.lastLogStrength, 0.001f)

        // Rapid manual zoom drag flushes cleanly on commitManualZoom.
        vm.setManualZoomRatio(2.5f)
        vm.setManualZoomRatio(3.8f)
        assertEquals(3.8f, vm.uiState.value.settings.zoomRatio, 0.001f)
        vm.commitManualZoom()
        assertEquals(3.8f, repo.lastZoomRatio, 0.001f)

        // Thermal state warning and user-triggered cooler profile switch
        repo.thermalState.value = ThermalState.SEVERE
        advanceUntilIdle()
        assertTrue(vm.uiState.value.thermalState.shouldWarnUser)

        vm.switchToCoolerProfile()
        advanceUntilIdle()
        assertEquals(VideoProfileKey.FHD_1080_30, vm.uiState.value.settings.preferredVideoProfile)
        assertEquals(VideoProfileKey.FHD_1080_30, repo.lastVideoProfile)
    }
}
