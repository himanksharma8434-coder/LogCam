package com.example.logcam.camera

import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Range
import android.util.Size
import kotlin.math.abs

enum class CameraFacing(val wireValue: String, val lensFacing: Int) {
    BACK("back", CameraCharacteristics.LENS_FACING_BACK),
    FRONT("front", CameraCharacteristics.LENS_FACING_FRONT);

    companion object {
        fun fromWire(value: String?): CameraFacing =
            entries.firstOrNull { it.wireValue == value } ?: BACK
    }
}

data class VideoProfileCapability(
    val width: Int,
    val height: Int,
    val fps: Int,
    val maxBitrateBps: Int,
) {
    fun toMap(): Map<String, Any> = mapOf(
        "width" to width,
        "height" to height,
        "fps" to fps,
        "maxBitrateBps" to maxBitrateBps,
    )
}

data class DiscoveredCamera(
    val cameraId: String,
    val facing: CameraFacing,
    val characteristics: CameraCharacteristics,
    val previewSize: Size,
    val sensorOrientation: Int,
    val hardwareLevel: String,
    val supportsToneCurve: Boolean,
    val maxCurvePoints: Int,
    val availableToneMapModes: IntArray,
    val supportsEdgeOff: Boolean,
    val supportsNoiseReductionOff: Boolean,
    val supportsVideoStabilizationOff: Boolean,
    val supportsManualSensor: Boolean,
    val supportsManualPostProcessing: Boolean,
    val availableAeModes: List<String>,
    val aeLockAvailable: Boolean,
    val isoRange: Pair<Int, Int>?,
    val exposureTimeRangeNs: Pair<Long, Long>?,
    val maxFrameDurationNs: Long?,
    val availableAwbModes: List<String>,
    val awbLockAvailable: Boolean,
    val supportsColorTransformMatrix: Boolean,
    val preferredStandardColorCorrectionMode: Int?,
    val availableAfModes: List<String>,
    val preferredAutoAfMode: Int?,
    val minimumFocusDistance: Float?,
    val previewFpsRange: Range<Int>?,
    val wbCalibration: WhiteBalanceCalibration,
    val supportedVideoProfiles: List<VideoProfileCapability>,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "cameraId" to cameraId,
        "facing" to facing.wireValue,
        "hardwareLevel" to hardwareLevel,
        "previewWidth" to previewSize.width,
        "previewHeight" to previewSize.height,
        "sensorOrientation" to sensorOrientation,
        "supportsToneCurve" to supportsToneCurve,
        "maxCurvePoints" to maxCurvePoints,
        "supportsEdgeOff" to supportsEdgeOff,
        "supportsNoiseReductionOff" to supportsNoiseReductionOff,
        "supportsVideoStabilizationOff" to supportsVideoStabilizationOff,
        "supportsManualSensor" to supportsManualSensor,
        "supportsManualPostProcessing" to supportsManualPostProcessing,
        "availableAeModes" to availableAeModes,
        "aeLockAvailable" to aeLockAvailable,
        "isoRange" to isoRange?.let { listOf(it.first, it.second) },
        "exposureTimeRangeNs" to exposureTimeRangeNs?.let { listOf(it.first, it.second) },
        "maxFrameDurationNs" to maxFrameDurationNs,
        "availableAwbModes" to availableAwbModes,
        "awbLockAvailable" to awbLockAvailable,
        "availableAfModes" to availableAfModes,
        "minimumFocusDistance" to minimumFocusDistance?.toDouble(),
        "supportedVideoProfiles" to supportedVideoProfiles.map { it.toMap() },
    )
}

/**
 * Runtime inspector that queries CameraManager, CameraCharacteristics, StreamConfigurationMap,
 * and MediaCodecList without hardcoding device ranges, sizes, or frame rates.
 */
object CameraCapabilitiesInspector {

    private data class CandidateProfile(val width: Int, val height: Int, val fps: Int)

    fun discoverMainCameras(cameraManager: CameraManager): List<DiscoveredCamera> {
        val hevcEncoders = findHevcVideoCapabilities()
        val selectedByFacing = linkedMapOf<CameraFacing, DiscoveredCamera>()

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

            if (selectedByFacing.containsKey(facing)) {
                continue
            }

            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
            val previewSize = selectPreviewSize(streamMap) ?: continue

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
                ?.let { it.lower to it.upper }
            val exposureRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                ?.let { it.lower to it.upper }
            val maxFrameDurationNs = chars.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION)

            val rawAeModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: IntArray(0)
            val availableAeModes = buildList {
                if (rawAeModes.contains(CameraMetadata.CONTROL_AE_MODE_ON)) add("auto")
                if (supportsManualSensor &&
                    rawAeModes.contains(CameraMetadata.CONTROL_AE_MODE_OFF) &&
                    isoRange != null &&
                    exposureRange != null
                ) {
                    add("manual")
                }
            }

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

            val rawAwbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: IntArray(0)
            val availableAwbModes = buildList {
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_AUTO)) add("auto")
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT)) add("daylight")
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT)) add("cloudy")
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_SHADE)) add("shade")
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT)) add("incandescent")
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT)) add("fluorescent")
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT)) add("warmFluorescent")
                if (rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_TWILIGHT)) add("twilight")
                if (supportsManualPostProcessing &&
                    supportsColorTransformMatrix &&
                    rawAwbModes.contains(CameraMetadata.CONTROL_AWB_MODE_OFF)
                ) {
                    add("manual")
                }
            }

            val minFocusDist = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                ?.takeIf { it > 0f }
            val rawAfModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
            val preferredAutoAfMode = when {
                rawAfModes.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO) ->
                    CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                rawAfModes.contains(CameraMetadata.CONTROL_AF_MODE_AUTO) ->
                    CameraMetadata.CONTROL_AF_MODE_AUTO
                else -> null
            }
            val availableAfModes = buildList {
                if (preferredAutoAfMode != null) add("auto")
                if (minFocusDist != null && rawAfModes.contains(CameraMetadata.CONTROL_AF_MODE_OFF)) {
                    add("manual")
                }
            }

            val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?: emptyArray()
            val previewFpsRange = selectPreviewFpsRange(fpsRanges)

            selectedByFacing[facing] = DiscoveredCamera(
                cameraId = cameraId,
                facing = facing,
                characteristics = chars,
                previewSize = previewSize,
                sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                hardwareLevel = mapHardwareLevel(chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)),
                supportsToneCurve = supportsToneCurve,
                maxCurvePoints = maxCurvePoints,
                availableToneMapModes = toneMapModes,
                supportsEdgeOff = edgeModes.contains(CameraMetadata.EDGE_MODE_OFF),
                supportsNoiseReductionOff = nrModes.contains(CameraMetadata.NOISE_REDUCTION_MODE_OFF),
                supportsVideoStabilizationOff = stabModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF),
                supportsManualSensor = supportsManualSensor,
                supportsManualPostProcessing = supportsManualPostProcessing,
                availableAeModes = availableAeModes,
                aeLockAvailable = chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
                isoRange = isoRange,
                exposureTimeRangeNs = exposureRange,
                maxFrameDurationNs = maxFrameDurationNs,
                availableAwbModes = availableAwbModes,
                awbLockAvailable = chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true,
                supportsColorTransformMatrix = supportsColorTransformMatrix,
                preferredStandardColorCorrectionMode = preferredStandardColorCorrectionMode,
                availableAfModes = availableAfModes,
                preferredAutoAfMode = preferredAutoAfMode,
                minimumFocusDistance = minFocusDist,
                previewFpsRange = previewFpsRange,
                wbCalibration = WhiteBalanceCalibration.fromCharacteristics(chars),
                supportedVideoProfiles = querySupportedVideoProfiles(chars, streamMap, hevcEncoders),
            )
        }

        return selectedByFacing.values.toList()
    }

    private fun selectPreviewFpsRange(ranges: Array<Range<Int>>): Range<Int>? {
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

    private fun querySupportedVideoProfiles(
        characteristics: CameraCharacteristics,
        streamMap: StreamConfigurationMap,
        hevcEncoders: List<MediaCodecInfo.VideoCapabilities>,
    ): List<VideoProfileCapability> {
        if (hevcEncoders.isEmpty()) return emptyList()
        val recorderSizes = streamMap.getOutputSizes(MediaRecorder::class.java) ?: return emptyList()
        val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: emptyArray()

        val candidates = listOf(
            CandidateProfile(3840, 2160, 30),
            CandidateProfile(1920, 1080, 30),
            CandidateProfile(1920, 1080, 60),
        )

        val profiles = mutableListOf<VideoProfileCapability>()
        for (candidate in candidates) {
            val matchingSize = recorderSizes.firstOrNull {
                it.width == candidate.width && it.height == candidate.height
            } ?: continue

            val minFrameDurationNs = streamMap.getOutputMinFrameDuration(MediaRecorder::class.java, matchingSize)
            val maxCameraFps = if (minFrameDurationNs > 0L) 1_000_000_000.0 / minFrameDurationNs else 0.0
            val hasCameraFpsRange = fpsRanges.any { it.upper >= candidate.fps }
            if (maxCameraFps + 0.5 < candidate.fps || !hasCameraFpsRange) {
                continue
            }

            val matchingEncoder = hevcEncoders.firstOrNull {
                it.areSizeAndRateSupported(candidate.width, candidate.height, candidate.fps.toDouble())
            } ?: continue

            profiles.add(
                VideoProfileCapability(
                    width = candidate.width,
                    height = candidate.height,
                    fps = candidate.fps,
                    maxBitrateBps = matchingEncoder.bitrateRange.upper,
                )
            )
        }
        return profiles
    }

    private fun findHevcVideoCapabilities(): List<MediaCodecInfo.VideoCapabilities> {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val hardwareFirst = mutableListOf<Pair<Boolean, MediaCodecInfo.VideoCapabilities>>()
        for (info in codecList.codecInfos) {
            if (!info.isEncoder) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias) continue
            if (!info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) }) {
                continue
            }
            val isHardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                    !info.name.startsWith("c2.android.", ignoreCase = true)
            }
            val caps = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC).videoCapabilities
                ?: continue
            hardwareFirst.add(isHardware to caps)
        }
        return hardwareFirst
            .sortedByDescending { it.first }
            .map { it.second }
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
