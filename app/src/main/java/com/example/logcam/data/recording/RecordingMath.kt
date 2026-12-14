package com.example.logcam.data.recording

import com.example.logcam.domain.model.CameraFacing
import kotlin.math.abs

/**
 * Pure helper for Camera2 orientation hints, A/V clock alignment, and storage thresholds.
 */
object RecordingMath {
    const val MIN_START_FREE_BYTES: Long = 50L * 1024L * 1024L
    const val MIN_ACTIVE_FREE_BYTES: Long = 30L * 1024L * 1024L

    fun computeMuxerOrientationHint(
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        facing: CameraFacing,
    ): Int {
        val normSensor = ((sensorOrientation % 360) + 360) % 360
        val normDisplay = ((displayRotationDegrees % 360) + 360) % 360
        return if (facing == CameraFacing.FRONT) {
            (normSensor + normDisplay) % 360
        } else {
            (normSensor - normDisplay + 360) % 360
        }
    }

    /**
     * Computes sample-accurate presentation timestamp in microseconds for an audio chunk at [sampleFrameIndex].
     */
    fun computeAudioSamplePtsUs(
        sampleFrameIndex: Long,
        sampleRateHz: Int,
    ): Long {
        require(sampleRateHz > 0) { "sampleRateHz must be positive" }
        return (sampleFrameIndex.coerceAtLeast(0L) * 1_000_000L) / sampleRateHz.toLong()
    }

    /**
     * Computes presentation timestamp in nanoseconds for an audio chunk starting at [chunkStartFrame]
     * given an [AudioTimestamp]-style reference ([refFramePosition], [refTimeNs]).
     */
    fun computeAudioChunkPtsNs(
        chunkStartFrame: Long,
        refFramePosition: Long,
        refTimeNs: Long,
        sampleRateHz: Int,
    ): Long {
        require(sampleRateHz > 0) { "sampleRateHz must be positive" }
        val deltaFrames = chunkStartFrame - refFramePosition
        return refTimeNs + (deltaFrames * 1_000_000_000L) / sampleRateHz.toLong()
    }

    /**
     * Converts the first encoded video frame timestamp (which may come from MONOTONIC, BOOTTIME,
     * or a 0-based encoder epoch) into CLOCK_MONOTONIC microseconds so audio alignment can never
     * inherit an epoch jump (such as 18 hours of deep sleep between BOOTTIME and MONOTONIC).
     */
    fun estimateVideoFrame0MonoUs(
        firstVideoCodecPtsUs: Long,
        nowMonoUs: Long,
        nowBootUs: Long,
        fps: Int,
    ): Long {
        val maxClockMatchDeltaUs = 5_000_000L
        val diffMono = abs(firstVideoCodecPtsUs - nowMonoUs)
        val diffBoot = abs(firstVideoCodecPtsUs - nowBootUs)
        return when {
            diffMono <= maxClockMatchDeltaUs && diffMono <= diffBoot -> firstVideoCodecPtsUs
            diffBoot <= maxClockMatchDeltaUs -> nowMonoUs - (nowBootUs - firstVideoCodecPtsUs)
            else -> {
                val framePeriodUs = if (fps > 0) 1_000_000L / fps.toLong() else 33_333L
                nowMonoUs - framePeriodUs
            }
        }
    }

    fun computeClampedAudioStartOffsetUs(
        firstKeptAudioMonoUs: Long,
        videoFrame0MonoUs: Long,
    ): Long = (firstKeptAudioMonoUs - videoFrame0MonoUs).coerceIn(0L, 250_000L)

    fun computeSyncedAudioRelPtsUs(
        rawAudioPtsUs: Long,
        audioBasePtsUs: Long,
        audioStartOffsetUs: Long,
        lastWrittenAudioPtsUs: Long,
    ): Long {
        val relSinceAudioBase = (rawAudioPtsUs - audioBasePtsUs).coerceAtLeast(0L)
        val targetPtsUs = audioStartOffsetUs + relSinceAudioBase
        return if (lastWrittenAudioPtsUs >= 0L && targetPtsUs <= lastWrittenAudioPtsUs) {
            lastWrittenAudioPtsUs + 1L
        } else {
            targetPtsUs
        }
    }

    /**
     * Checks whether a hardware audio timestamp lies in the same epoch as [clockNowNs].
     */
    fun isAudioTimestampSane(refTimeNs: Long, clockNowNs: Long): Boolean =
        refTimeNs > 0L && abs(clockNowNs - refTimeNs) < 2_000_000_000L

    /**
     * Ensures strictly monotonic muxer presentation timestamps per track.
     */
    fun monotonicRelativePtsUs(rawPtsUs: Long, basePtsUs: Long, lastWrittenPtsUs: Long): Long {
        val rel = (rawPtsUs - basePtsUs).coerceAtLeast(0L)
        return if (lastWrittenPtsUs >= 0L && rel <= lastWrittenPtsUs) {
            lastWrittenPtsUs + 1L
        } else {
            rel
        }
    }

    fun chooseAudioTimebaseUseBoottime(
        timestampSourceRealtime: Boolean,
        sampleVideoPtsUs: Long?,
        elapsedRealtimeUs: Long,
        uptimeMonotonicUs: Long,
    ): Boolean {
        if (sampleVideoPtsUs != null) {
            val diffBoottime = abs(sampleVideoPtsUs - elapsedRealtimeUs)
            val diffMonotonic = abs(sampleVideoPtsUs - uptimeMonotonicUs)
            if (diffBoottime < 5_000_000L || diffMonotonic < 5_000_000L) {
                return diffBoottime <= diffMonotonic
            }
        }
        return timestampSourceRealtime
    }
}
