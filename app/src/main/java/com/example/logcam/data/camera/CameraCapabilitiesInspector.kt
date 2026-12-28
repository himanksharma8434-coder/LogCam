package com.example.logcam.data.camera

import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Range
import android.util.Size
import com.example.logcam.domain.model.ActiveArrayBounds
import com.example.logcam.domain.model.AudioEncoderCapability
import com.example.logcam.domain.model.CameraCapabilities
import com.example.logcam.domain.model.CameraFacing
import com.example.logcam.domain.model.RecordingAspectRatio
import com.example.logcam.domain.model.VideoCodec
import com.example.logcam.domain.model.VideoProfileCapability
import com.example.logcam.domain.model.WhiteBalanceMode
import kotlin.math.abs
import kotlin.math.roundToInt

data class InternalCameraInfo(
    val publicCapabilities: CameraCapabilities,
    val availableToneMapModes: IntArray,
    val preferredStandardColorCorrectionMode: Int?,
    val preferredAutoAfMode: Int?,
    val supportsTapAfAuto: Boolean = false,
    val previewFpsRange: Range<Int>?,
    val availableFpsRanges: List<Range<Int>>,
    val wbCalibration: WhiteBalanceCalibration,
    val opticalTelephotoInfo: InternalCameraInfo? = null,
) {
    fun recordFpsRangeFor(fps: Int): Range<Int>? {
        return availableFpsRanges.firstOrNull { it.lower == fps && it.upper == fps }
            ?: availableFpsRanges.filter { it.upper == fps }.maxByOrNull { it.lower }
            ?: availableFpsRanges.firstOrNull { it.upper >= fps && it.lower <= fps }
    }
}

/**
 * Queries CameraManager, CameraCharacteristics, StreamConfigurationMap, and MediaCodecList
 * at runtime. Never hardcodes ranges, sizes, or frame rates.
 */
object CameraCapabilitiesInspector {

    private data class CandidateProfile(
        val width: Int,
        val height: Int,
        val fps: Int,
        val targetBitrateBps: Int,
        val codec: VideoCodec,
    )

    private data class VideoEncoderMeta(
        val codec: VideoCodec,
        val name: String,
        val videoCapabilities: MediaCodecInfo.VideoCapabilities,
        val supportsMain8Bit: Boolean,
        val supportsVbr: Boolean,
        val isHardware: Boolean,
    )

    fun discoverMainCameras(cameraManager: CameraManager): List<InternalCameraInfo> {
        val videoEncoders = findVideoEncoders()
        val aacCapability48k = findAacAudioCapability(sampleRateHz = 48_000)
        val aacCapability44k = findAacAudioCapability(sampleRateHz = 44_100)
        val backCandidates = mutableListOf<InternalCameraInfo>()
        var selectedFront: InternalCameraInfo? = null

        for (cameraId in cameraManager.cameraIdList) {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_SYSTEM_CAMERA)
            ) {
                continue
            }
            if (!caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) {
                continue
            }

            val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> CameraFacing.BACK
                CameraCharacteristics.LENS_FACING_FRONT -> CameraFacing.FRONT
                else -> continue
            }

            if (facing == CameraFacing.FRONT && selectedFront != null) {
                continue
            }

            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
            val previewSizesByRatio = selectPreviewSizesByRatio(streamMap)
            val previewSize = previewSizesByRatio[RecordingAspectRatio.RATIO_16_9]
                ?: selectPreviewSize(streamMap)
                ?: continue

            val toneMapModes = chars.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: IntArray(0)
            val maxCurvePoints = chars.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 0
            val supportsToneCurve =
                toneMapModes.contains(CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE) && maxCurvePoints >= 2

            val edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: IntArray(0)
            val nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: IntArray(0)
            val stabModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)

            val supportsManualSensor =
                caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
            val supportsManualPostProcessing =
                caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)

            val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                ?.let { it.lower..it.upper }
            val exposureRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                ?.let { it.lower..it.upper }
            val maxFrameDurationNs = chars.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION)

            val rawAeModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: IntArray(0)
            val supportsManualExposure = supportsManualSensor &&
                rawAeModes.contains(CameraMetadata.CONTROL_AE_MODE_OFF) &&
                isoRange != null &&
                exposureRange != null

            val rawColorCorrectionModes =
                chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_MODES) ?: IntArray(0)
            val supportsColorTransformMatrix =
                rawColorCorrectionModes.contains(CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            val preferredStandardColorCorrectionMode = when {
                rawColorCorrectionModes.contains(CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY) ->
                    CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY
                rawColorCorrectionModes.contains(CameraMetadata.COLOR_CORRECTION_MODE_FAST) ->
                    CameraMetadata.COLOR_CORRECTION_MODE_FAST
                else -> null
            }

            val awbLockAvailable = chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true
            val rawAwbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0)
            val availableWbModes = buildList {
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_AUTO)) {
                    add(WhiteBalanceMode.AUTO)
                    if (awbLockAvailable) add(WhiteBalanceMode.LOCK)
                }
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT)) add(WhiteBalanceMode.DAYLIGHT)
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT)) add(WhiteBalanceMode.CLOUDY)
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_SHADE)) add(WhiteBalanceMode.SHADE)
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT)) add(WhiteBalanceMode.INCANDESCENT)
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT)) add(WhiteBalanceMode.FLUORESCENT)
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT)) add(WhiteBalanceMode.WARM_FLUORESCENT)
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_TWILIGHT)) add(WhiteBalanceMode.TWILIGHT)
                if (supportsManualPostProcessing &&
                    supportsColorTransformMatrix &&
                    rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_OFF)
                ) {
                    add(WhiteBalanceMode.MANUAL)
                }
            }

            val minFocusDist = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                ?.takeIf { it > 0f }
            val rawAfModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
            val supportsTapAfAuto = rawAfModes.contains(CameraMetadata.CONTROL_AF_MODE_AUTO)
            val preferredAutoAfMode = when {
                rawAfModes.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE) ->
                    CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                rawAfModes.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO) ->
                    CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                supportsTapAfAuto ->
                    CameraMetadata.CONTROL_AF_MODE_AUTO
                else -> null
            }
            val supportsManualFocus =
                minFocusDist != null && rawAfModes.contains(CameraMetadata.CONTROL_AF_MODE_OFF)

            val fpsRanges = (chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?: emptyArray()).toList()
            val timestampSourceRealtime =
                chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                    CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME

            val activeArrayBounds = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let {
                ActiveArrayBounds(it.left, it.top, it.width(), it.height())
            }
            val maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
            val aeCompRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                ?.takeIf { it.lower < it.upper }
                ?.let { it.lower..it.upper }
            val aeCompStepEv = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
                ?.let { if (it.denominator == 0) 0f else it.toFloat() }
                ?: 0f

            val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) ?: FloatArray(0)
            val primaryFocalLengthMm = focalLengths.firstOrNull { it > 0f }
            val sensorPhysicalWidthMm = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                ?.width
                ?.takeIf { it > 0f }
            val apiZoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                    ?.takeIf { it.lower > 0f && it.upper >= it.lower }
            } else {
                null
            }
            val maxDigitalZoom = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)
                ?.takeIf { it >= 1f }
                ?: 1f
            val zoomRatioRange = if (apiZoomRange != null) {
                apiZoomRange.lower..apiZoomRange.upper
            } else {
                1f..maxDigitalZoom
            }
            val usesControlZoomRatio = apiZoomRange != null
            val isLogicalMultiCamera = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
            val physicalLensCount = if (isLogicalMultiCamera && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                chars.physicalCameraIds.size.coerceAtLeast(1)
            } else {
                focalLengths.distinct().size.coerceAtLeast(1)
            }

            val hardwareLevel = mapHardwareLevel(chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL))
            val publicCapabilities = CameraCapabilities(
                cameraId = cameraId,
                facing = facing,
                hardwareLevel = hardwareLevel,
                previewSize = previewSize,
                sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                timestampSourceRealtime = timestampSourceRealtime,
                activeArrayBounds = activeArrayBounds,
                maxAfRegions = maxAfRegions,
                supportsToneCurve = supportsToneCurve,
                maxCurvePoints = maxCurvePoints,
                supportsEdgeOff = edgeModes.contains(CameraMetadata.EDGE_MODE_OFF),
                supportsNoiseReductionOff = nrModes.contains(CameraMetadata.NOISE_REDUCTION_MODE_OFF),
                supportsVideoStabilizationOff = stabModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF),
                supportsManualSensor = supportsManualSensor,
                supportsManualPostProcessing = supportsManualPostProcessing,
                supportsManualExposure = supportsManualExposure,
                aeLockAvailable = chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
                aeCompensationRange = aeCompRange,
                aeCompensationStepEv = aeCompStepEv,
                isoRange = isoRange,
                exposureTimeRangeNs = exposureRange,
                maxFrameDurationNs = maxFrameDurationNs,
                availableWhiteBalanceModes = availableWbModes,
                awbLockAvailable = awbLockAvailable,
                supportsManualFocus = supportsManualFocus,
                minimumFocusDistance = minFocusDist,
                focalLengthMm = primaryFocalLengthMm,
                sensorPhysicalWidthMm = sensorPhysicalWidthMm,
                zoomRatioRange = zoomRatioRange,
                usesControlZoomRatio = usesControlZoomRatio,
                isLogicalMultiCamera = isLogicalMultiCamera,
                physicalLensCount = physicalLensCount,
                supportedVideoProfiles = querySupportedVideoProfiles(
                    characteristics = chars,
                    streamMap = streamMap,
                    videoEncoders = videoEncoders,
                    hardwareLevel = hardwareLevel,
                    previewSize = previewSize,
                ),
                audioCapability = aacCapability48k,
                fallbackAudioCapability = aacCapability44k,
                previewSizesByRatio = previewSizesByRatio,
            )

            val info = InternalCameraInfo(
                publicCapabilities = publicCapabilities,
                availableToneMapModes = toneMapModes,
                preferredStandardColorCorrectionMode = preferredStandardColorCorrectionMode,
                preferredAutoAfMode = preferredAutoAfMode,
                supportsTapAfAuto = supportsTapAfAuto,
                previewFpsRange = selectPreviewFpsRange(fpsRanges),
                availableFpsRanges = fpsRanges,
                wbCalibration = WhiteBalanceCalibration.fromCharacteristics(chars),
            )
            when (facing) {
                CameraFacing.BACK -> backCandidates.add(info)
                CameraFacing.FRONT -> selectedFront = info
            }
        }

        val result = mutableListOf<InternalCameraInfo>()
        val mainBack = backCandidates.firstOrNull()
        if (mainBack != null) {
            val teleCandidate = backCandidates.drop(1).firstOrNull { candidate ->
                ZoomHelper.isOpticalTelephotoCandidate(
                    mainFocalLengthMm = mainBack.publicCapabilities.focalLengthMm,
                    candidateFocalLengthMm = candidate.publicCapabilities.focalLengthMm,
                    mainSensorWidthMm = mainBack.publicCapabilities.sensorPhysicalWidthMm,
                    candidateSensorWidthMm = candidate.publicCapabilities.sensorPhysicalWidthMm,
                )
            }
            if (teleCandidate != null) {
                result.add(
                    mainBack.copy(
                        publicCapabilities = mainBack.publicCapabilities.copy(
                            opticalTelephotoCameraId = teleCandidate.publicCapabilities.cameraId,
                            opticalTelephotoFocalLengthMm = teleCandidate.publicCapabilities.focalLengthMm,
                        ),
                        opticalTelephotoInfo = teleCandidate,
                    ),
                )
            } else {
                result.add(mainBack)
            }
        }
        if (selectedFront != null) {
            result.add(selectedFront)
        }
        return result
    }

    private fun selectPreviewFpsRange(ranges: List<Range<Int>>): Range<Int>? {
        if (ranges.isEmpty()) return null
        return ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
            ?: ranges.filter { it.upper == 30 }.maxByOrNull { it.lower }
            ?: ranges.filter { it.upper >= 24 }.minByOrNull { it.upper - it.lower }
            ?: ranges.firstOrNull()
    }

    private fun selectPreviewSize(streamMap: StreamConfigurationMap): Size? {
        val sizes = streamMap.getOutputSizes(SurfaceTexture::class.java) ?: return null
        if (sizes.isEmpty()) return null

        val sixteenByNine = sizes.filter { size ->
            size.height > 0 && abs(size.width.toDouble() / size.height.toDouble() - 16.0 / 9.0) < 0.02
        }

        val preferred = sixteenByNine
            .filter { it.width <= 1920 && it.height <= 1080 }
            .maxByOrNull { it.width * it.height }
            ?: sixteenByNine.maxByOrNull { it.width * it.height }

        return preferred ?: sizes
            .filter { it.width <= 1920 && it.height <= 1080 }
            .maxByOrNull { it.width * it.height }
            ?: sizes.maxByOrNull { it.width * it.height }
    }

    private fun selectPreviewSizesByRatio(streamMap: StreamConfigurationMap): Map<RecordingAspectRatio, Size> {
        val sizes = streamMap.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        return selectPreviewSizesByRatio(sizes)
    }

    internal fun selectPreviewSizesByRatio(sizes: List<Size>): Map<RecordingAspectRatio, Size> {
        if (sizes.isEmpty()) return emptyMap()
        val map = linkedMapOf<RecordingAspectRatio, Size>()
        for (ratio in RecordingAspectRatio.entries) {
            val selected = selectBestPreviewSize(sizes, ratio)
            if (selected != null) {
                map[ratio] = selected
            }
        }
        return map
    }

    internal fun selectBestPreviewSize(sizes: List<Size>, ratio: RecordingAspectRatio): Size? {
        val chosen = selectBestPreviewDims(sizes.map { it.width to it.height }, ratio) ?: return null
        return sizes.firstOrNull { it.width == chosen.first && it.height == chosen.second }
    }

    /**
     * Picks the largest preview size matching [ratio] capped at <= 1080p vertical resolution
     * (never 4K preview) to protect GPU/SurfaceFlinger bandwidth.
     */
    internal fun selectBestPreviewDims(
        dims: List<Pair<Int, Int>>,
        ratio: RecordingAspectRatio,
    ): Pair<Int, Int>? {
        val matching = dims.filter { (w, h) -> ratio.matches(w, h) }
        if (matching.isEmpty()) return null
        val maxPreviewPixels = 2400L * 1080L
        return matching
            .filter { (w, h) ->
                h <= 1080 &&
                    w <= 2400 &&
                    w.toLong() * h.toLong() <= maxPreviewPixels
            }
            .maxByOrNull { (w, h) -> w * h }
            ?: matching
                .filter { (w, h) -> w <= 1920 && h <= 1080 }
                .maxByOrNull { (w, h) -> w * h }
            ?: matching.minByOrNull { (w, h) -> w * h }
    }

    private fun querySupportedVideoProfiles(
        characteristics: CameraCharacteristics,
        streamMap: StreamConfigurationMap,
        videoEncoders: List<VideoEncoderMeta>,
        hardwareLevel: String,
        previewSize: Size,
    ): List<VideoProfileCapability> {
        if (videoEncoders.isEmpty()) return emptyList()
        val codecSizes = streamMap.getOutputSizes(MediaCodec::class.java)
            ?: streamMap.getOutputSizes(MediaRecorder::class.java)
            ?: return emptyList()
        val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: emptyArray()

        val candidates = mutableListOf(
            CandidateProfile(3840, 2160, 30, targetBitrateBps = 90_000_000, codec = VideoCodec.HEVC),
            CandidateProfile(1920, 1080, 30, targetBitrateBps = 45_000_000, codec = VideoCodec.HEVC),
            CandidateProfile(1920, 1080, 60, targetBitrateBps = 65_000_000, codec = VideoCodec.HEVC),
            CandidateProfile(1280, 720, 30, targetBitrateBps = 24_000_000, codec = VideoCodec.HEVC),
            CandidateProfile(3840, 2160, 30, targetBitrateBps = 90_000_000, codec = VideoCodec.H264),
            CandidateProfile(1920, 1080, 30, targetBitrateBps = 45_000_000, codec = VideoCodec.H264),
            CandidateProfile(1920, 1080, 60, targetBitrateBps = 65_000_000, codec = VideoCodec.H264),
            CandidateProfile(1280, 720, 30, targetBitrateBps = 24_000_000, codec = VideoCodec.H264),
        )

        // Dynamically add top hardware-supported sizes for Full (~20:9), 4:3, and 1:1 aspect ratios.
        for (ratio in listOf(
            RecordingAspectRatio.RATIO_FULL,
            RecordingAspectRatio.RATIO_4_3,
            RecordingAspectRatio.RATIO_1_1,
        )) {
            val ratioSizes = codecSizes
                .filter { sz ->
                    sz.width >= 720 &&
                        sz.height >= 720 &&
                        sz.width <= 4096 &&
                        sz.width % 2 == 0 &&
                        sz.height % 2 == 0 &&
                        ratio.matches(sz.width, sz.height)
                }
                .sortedByDescending { it.width * it.height }

            for (sz in ratioSizes.distinctBy { it.height }) {
                val bitrate = (45_000_000.0 * (sz.width.toDouble() * sz.height.toDouble()) / (1920.0 * 1080.0))
                    .roundToInt()
                    .coerceIn(24_000_000, 95_000_000)
                candidates.add(CandidateProfile(sz.width, sz.height, 30, targetBitrateBps = bitrate, codec = VideoCodec.HEVC))
                candidates.add(CandidateProfile(sz.width, sz.height, 30, targetBitrateBps = bitrate, codec = VideoCodec.H264))
            }
        }

        val profiles = mutableListOf<VideoProfileCapability>()
        for (candidate in candidates) {
            if (hardwareLevel == "LEGACY" && candidate.width > maxOf(previewSize.width, 1920)) {
                continue
            }
            val matchingSize = codecSizes.firstOrNull {
                it.width == candidate.width && it.height == candidate.height
            } ?: continue

            val minFrameDurationNs = streamMap.getOutputMinFrameDuration(MediaCodec::class.java, matchingSize)
                .takeIf { it > 0L }
                ?: streamMap.getOutputMinFrameDuration(MediaRecorder::class.java, matchingSize)
            val maxCameraFps = if (minFrameDurationNs > 0L) 1_000_000_000.0 / minFrameDurationNs else 0.0
            val hasCameraFpsRange = fpsRanges.any { it.upper >= candidate.fps }
            if (maxCameraFps + 0.5 < candidate.fps || !hasCameraFpsRange) {
                continue
            }

            val matchingEncoder = videoEncoders.firstOrNull { encoder ->
                encoder.codec == candidate.codec &&
                    encoder.videoCapabilities.areSizeAndRateSupported(
                        candidate.width,
                        candidate.height,
                        candidate.fps.toDouble(),
                    )
            } ?: continue

            val bitrateRange = matchingEncoder.videoCapabilities.bitrateRange
            val clampedBitrate = candidate.targetBitrateBps.coerceIn(bitrateRange.lower, bitrateRange.upper)

            profiles.add(
                VideoProfileCapability(
                    width = candidate.width,
                    height = candidate.height,
                    fps = candidate.fps,
                    targetBitrateBps = clampedBitrate,
                    minBitrateBps = bitrateRange.lower,
                    maxBitrateBps = bitrateRange.upper,
                    encoderName = matchingEncoder.name,
                    supportsMainProfile8Bit = matchingEncoder.supportsMain8Bit,
                    supportsVbrBitrateMode = matchingEncoder.supportsVbr,
                    codec = candidate.codec,
                )
            )
        }
        return profiles
            .distinctBy { it.key }
    }

    private fun findVideoEncoders(): List<VideoEncoderMeta> {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val encoders = mutableListOf<VideoEncoderMeta>()
        for (info in codecList.codecInfos) {
            if (!info.isEncoder) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias) continue
            val isHardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                    !info.name.startsWith("c2.android.", ignoreCase = true)
            }
            // Hardware video encoders only: software encoders cannot sustain 4K/high-bitrate capture.
            if (!isHardware) continue
            for (codec in VideoCodec.entries) {
                if (!info.supportedTypes.any { it.equals(codec.mimeType, ignoreCase = true) }) {
                    continue
                }
                val caps = info.getCapabilitiesForType(codec.mimeType)
                val videoCaps = caps.videoCapabilities ?: continue
                val targetProfile = when (codec) {
                    VideoCodec.HEVC -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
                    VideoCodec.H264 -> MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                }
                val supportsMain = caps.profileLevels.any { it.profile == targetProfile }
                val supportsVbr = caps.encoderCapabilities
                    ?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) == true
                encoders.add(
                    VideoEncoderMeta(
                        codec = codec,
                        name = info.name,
                        videoCapabilities = videoCaps,
                        supportsMain8Bit = supportsMain,
                        supportsVbr = supportsVbr,
                        isHardware = isHardware,
                    )
                )
            }
        }
        return encoders.sortedWith(compareByDescending<VideoEncoderMeta> { it.isHardware }.thenBy { it.codec.ordinal })
    }

    private fun findAacAudioCapability(sampleRateHz: Int): AudioEncoderCapability? {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val candidates = mutableListOf<Pair<Boolean, AudioEncoderCapability>>()
        for (info in codecList.codecInfos) {
            if (!info.isEncoder) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias) continue
            if (!info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true) }) {
                continue
            }
            val caps = info.getCapabilitiesForType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val audioCaps = caps.audioCapabilities ?: continue
            if (!audioCaps.isSampleRateSupported(sampleRateHz)) continue

            val isHardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                    !info.name.startsWith("c2.android.", ignoreCase = true)
            }
            val bitrateRange = audioCaps.bitrateRange
            val targetBitrate = 192_000.coerceIn(bitrateRange.lower, bitrateRange.upper)
            candidates.add(
                isHardware to AudioEncoderCapability(
                    encoderName = info.name,
                    sampleRateHz = sampleRateHz,
                    targetBitrateBps = targetBitrate,
                    minBitrateBps = bitrateRange.lower,
                    maxBitrateBps = bitrateRange.upper,
                    maxInputChannelCount = audioCaps.maxInputChannelCount.coerceAtLeast(1),
                )
            )
        }
        return candidates.sortedByDescending { it.first }.firstOrNull()?.second
    }

    private fun mapHardwareLevel(level: Int?): String = when (level) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> "UNKNOWN"
    }
}
