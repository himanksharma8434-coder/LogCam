package com.example.logcam.domain.model

import android.util.Size
import kotlin.math.abs

enum class RecordingAspectRatio(
    val label: String,
    val wireValue: String,
    val targetRatio: Float,
    private val tolerance: Float,
) {
    RATIO_16_9("16:9", "16:9", 16f / 9f, 0.08f),
    RATIO_FULL("FULL", "full", 2.22f, 0.26f),
    RATIO_4_3("4:3", "4:3", 4f / 3f, 0.08f),
    RATIO_1_1("1:1", "1:1", 1f, 0.06f),
    ;

    fun matches(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val ratio = width.toFloat() / height.toFloat()
        return abs(ratio - targetRatio) <= tolerance
    }

    companion object {
        fun fromWire(value: String?): RecordingAspectRatio =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: RATIO_16_9

        fun inferFromSize(width: Int, height: Int): RecordingAspectRatio {
            if (width <= 0 || height <= 0) return RATIO_16_9
            return entries.firstOrNull { it.matches(width, height) } ?: RATIO_16_9
        }
    }
}

data class ActiveArrayBounds(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

enum class VideoCodec(
    val mimeType: String,
    val label: String,
    val wireValue: String,
) {
    HEVC("video/hevc", "HEVC", "hevc"),
    H264("video/avc", "H.264", "h264"),
    ;

    companion object {
        fun fromWire(value: String?): VideoCodec = when (value?.lowercase()) {
            "h264", "avc" -> H264
            else -> HEVC
        }
    }
}

data class VideoProfileKey(
    val width: Int,
    val height: Int,
    val fps: Int,
    val codec: VideoCodec = VideoCodec.HEVC,
) {
    val aspectRatio: RecordingAspectRatio
        get() = RecordingAspectRatio.inferFromSize(width, height)

    val label: String
        get() {
            val base = when {
                aspectRatio == RecordingAspectRatio.RATIO_16_9 && width >= 3840 -> "4K$fps"
                aspectRatio == RecordingAspectRatio.RATIO_16_9 && height >= 1080 -> "1080p$fps"
                aspectRatio == RecordingAspectRatio.RATIO_FULL && height >= 1000 -> "FULL$fps"
                else -> "${height}p$fps"
            }
            return if (codec == VideoCodec.HEVC) base else "$base H264"
        }

    companion object {
        val UHD_4K_30 = VideoProfileKey(3840, 2160, 30, VideoCodec.HEVC)
        val FHD_1080_30 = VideoProfileKey(1920, 1080, 30, VideoCodec.HEVC)
    }
}

data class VideoProfileCapability(
    val width: Int,
    val height: Int,
    val fps: Int,
    val targetBitrateBps: Int,
    val minBitrateBps: Int,
    val maxBitrateBps: Int,
    val encoderName: String,
    val supportsMainProfile8Bit: Boolean,
    val supportsVbrBitrateMode: Boolean = false,
    val codec: VideoCodec = VideoCodec.HEVC,
) {
    val key: VideoProfileKey
        get() = VideoProfileKey(width, height, fps, codec)

    val aspectRatio: RecordingAspectRatio
        get() = key.aspectRatio

    val label: String
        get() = key.label

    val estimatedMbPerMinute: Int
        get() = ((targetBitrateBps.toDouble() * 60.0) / (8.0 * 1024.0 * 1024.0)).toInt()
}

data class AudioEncoderCapability(
    val encoderName: String,
    val sampleRateHz: Int,
    val targetBitrateBps: Int,
    val minBitrateBps: Int,
    val maxBitrateBps: Int,
    val maxInputChannelCount: Int,
)

data class CameraCapabilities(
    val cameraId: String,
    val facing: CameraFacing,
    val hardwareLevel: String,
    val previewSize: Size,
    val sensorOrientation: Int,
    val timestampSourceRealtime: Boolean,
    val activeArrayBounds: ActiveArrayBounds?,
    val maxAfRegions: Int,
    val supportsToneCurve: Boolean,
    val maxCurvePoints: Int,
    val supportsEdgeOff: Boolean,
    val supportsNoiseReductionOff: Boolean,
    val supportsVideoStabilizationOff: Boolean,
    val supportsManualSensor: Boolean,
    val supportsManualPostProcessing: Boolean,
    val supportsManualExposure: Boolean,
    val aeLockAvailable: Boolean,
    val aeCompensationRange: IntRange?,
    val aeCompensationStepEv: Float,
    val isoRange: IntRange?,
    val exposureTimeRangeNs: LongRange?,
    val maxFrameDurationNs: Long?,
    val availableWhiteBalanceModes: List<WhiteBalanceMode>,
    val awbLockAvailable: Boolean,
    val supportsManualFocus: Boolean,
    val minimumFocusDistance: Float?,
    val focalLengthMm: Float? = null,
    val sensorPhysicalWidthMm: Float? = null,
    val zoomRatioRange: ClosedFloatingPointRange<Float> = 1f..1f,
    val usesControlZoomRatio: Boolean = false,
    val isLogicalMultiCamera: Boolean = false,
    val physicalLensCount: Int = 1,
    val opticalTelephotoCameraId: String? = null,
    val opticalTelephotoFocalLengthMm: Float? = null,
    val supportedVideoProfiles: List<VideoProfileCapability>,
    val audioCapability: AudioEncoderCapability?,
    val fallbackAudioCapability: AudioEncoderCapability? = null,
    val previewSizesByRatio: Map<RecordingAspectRatio, Size> = emptyMap(),
) {
    val minZoomRatio: Float
        get() = zoomRatioRange.start

    val maxZoomRatio: Float
        get() = zoomRatioRange.endInclusive

    val supportsZoom2x: Boolean
        get() = zoomRatioRange.endInclusive >= 2.0f || opticalTelephotoCameraId != null

    val maxManualZoomRatio: Float
        get() {
            val teleFloor = if (opticalTelephotoCameraId != null) 2.0f else 1.0f
            val deviceMax = maxOf(zoomRatioRange.endInclusive, teleFloor)
            return minOf(MAX_MANUAL_ZOOM_CAP, deviceMax).coerceAtLeast(minZoomRatio)
        }

    val supportsManualZoom: Boolean
        get() = maxManualZoomRatio > minZoomRatio + 0.05f

    val hasAccessibleOptical2x: Boolean
        get() = opticalTelephotoCameraId != null ||
            (isLogicalMultiCamera && physicalLensCount > 1 && supportsZoom2x)

    companion object {
        const val MAX_MANUAL_ZOOM_CAP = 6.0f
    }

    val supportsManualWhiteBalance: Boolean
        get() = availableWhiteBalanceModes.contains(WhiteBalanceMode.MANUAL)

    val supportsEvCompensation: Boolean
        get() = aeCompensationRange != null &&
            aeCompensationRange.first < aeCompensationRange.last &&
            aeCompensationStepEv > 0f

    val supportsTapToFocus: Boolean
        get() = maxAfRegions > 0 && activeArrayBounds != null

    fun profileFor(
        width: Int,
        height: Int,
        fps: Int,
        codec: VideoCodec = VideoCodec.HEVC,
    ): VideoProfileCapability? =
        supportedVideoProfiles.firstOrNull {
            it.width == width && it.height == height && it.fps == fps && it.codec == codec
        }

    fun profileFor(key: VideoProfileKey): VideoProfileCapability? =
        profileFor(key.width, key.height, key.fps, key.codec)

    fun recommendedFallbackProfile(preferred: VideoProfileKey?): VideoProfileCapability? {
        if (preferred == null) return supportedVideoProfiles.firstOrNull()
        return profileFor(preferred.width, preferred.height, preferred.fps, preferred.codec)
            ?: supportedVideoProfiles.firstOrNull {
                it.width == preferred.width && it.height == preferred.height && it.fps == preferred.fps
            }
            ?: supportedVideoProfiles.firstOrNull { it.height == 1080 && it.fps == 30 }
            ?: supportedVideoProfiles.firstOrNull { it.height == 720 && it.fps == 30 }
            ?: supportedVideoProfiles.firstOrNull()
    }

    fun resolveVideoProfile(
        preferred: VideoProfileKey?,
        allowFallback: Boolean = false,
    ): VideoProfileCapability? {
        if (preferred == null) return supportedVideoProfiles.firstOrNull()
        profileFor(preferred)?.let { return it }
        return if (allowFallback) recommendedFallbackProfile(preferred) else null
    }

    fun previewSizeFor(ratio: RecordingAspectRatio): Size =
        previewSizesByRatio[ratio] ?: previewSize

    val supportedAspectRatios: List<RecordingAspectRatio>
        get() = RecordingAspectRatio.entries.filter { ratio ->
            supportedVideoProfiles.any { it.aspectRatio == ratio }
        }.ifEmpty { listOf(RecordingAspectRatio.RATIO_16_9) }

    fun profilesForRatio(ratio: RecordingAspectRatio): List<VideoProfileCapability> =
        supportedVideoProfiles.filter { it.aspectRatio == ratio }

    fun bestProfileForRatio(
        ratio: RecordingAspectRatio,
        preferredCodec: VideoCodec = VideoCodec.HEVC,
    ): VideoProfileCapability? {
        val matching = profilesForRatio(ratio)
        if (matching.isEmpty()) return null
        return matching.firstOrNull { it.codec == preferredCodec } ?: matching.first()
    }
}
