package com.example.logcam.data.recording

import com.example.logcam.domain.model.CameraFacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingMathTest {

    @Test
    fun computeMuxerOrientationHint_handlesBackAndFrontInLandscape() {
        assertEquals(0, RecordingMath.computeMuxerOrientationHint(90, 90, CameraFacing.BACK))
        assertEquals(180, RecordingMath.computeMuxerOrientationHint(90, 270, CameraFacing.BACK))
        assertEquals(90, RecordingMath.computeMuxerOrientationHint(90, 0, CameraFacing.BACK))

        assertEquals(0, RecordingMath.computeMuxerOrientationHint(270, 90, CameraFacing.FRONT))
        assertEquals(180, RecordingMath.computeMuxerOrientationHint(270, 270, CameraFacing.FRONT))
    }

    @Test
    fun computeAudioSamplePtsUs_advancesSmoothlyAt48kHz() {
        assertEquals(0L, RecordingMath.computeAudioSamplePtsUs(0L, 48_000))
        assertEquals(21_333L, RecordingMath.computeAudioSamplePtsUs(1_024L, 48_000))
        assertEquals(100_000L, RecordingMath.computeAudioSamplePtsUs(4_800L, 48_000))
    }

    @Test
    fun computeAudioChunkPtsNs_advancesPreciselyAt48kHz() {
        val baseNs = 10_000_000_000L
        val pts = RecordingMath.computeAudioChunkPtsNs(
            chunkStartFrame = 9600L,
            refFramePosition = 4800L,
            refTimeNs = baseNs,
            sampleRateHz = 48_000,
        )
        assertEquals(baseNs + 100_000_000L, pts)
    }

    @Test
    fun estimateVideoFrame0MonoUs_handlesEighteenHourBoottimeVsMonotonicOffsetAndZeroBasedEncoder() {
        val eighteenHoursUs = 18L * 3600L * 1_000_000L
        val nowMonoUs = 7_200_000_000L
        val nowBootUs = nowMonoUs + eighteenHoursUs

        // Case 1: Video uses BOOTTIME (~18h ahead of MONOTONIC)
        val boottimeVideoPts = nowBootUs - 40_000L
        assertEquals(
            nowMonoUs - 40_000L,
            RecordingMath.estimateVideoFrame0MonoUs(boottimeVideoPts, nowMonoUs, nowBootUs, 30),
        )

        // Case 2: Video uses MONOTONIC
        val monotonicVideoPts = nowMonoUs - 35_000L
        assertEquals(
            monotonicVideoPts,
            RecordingMath.estimateVideoFrame0MonoUs(monotonicVideoPts, nowMonoUs, nowBootUs, 30),
        )

        // Case 3: Encoder outputs 0-based PTS
        assertEquals(
            nowMonoUs - 33_333L,
            RecordingMath.estimateVideoFrame0MonoUs(0L, nowMonoUs, nowBootUs, 30),
        )
    }

    @Test
    fun syncedAudioRelPtsUs_neverJumpsHoursAndStaysStrictlyMonotonic() {
        val offset = RecordingMath.computeClampedAudioStartOffsetUs(
            firstKeptAudioMonoUs = 10_012_000L,
            videoFrame0MonoUs = 10_000_000L,
        )
        assertEquals(12_000L, offset)

        val clamped = RecordingMath.computeClampedAudioStartOffsetUs(
            firstKeptAudioMonoUs = 75_000_000_000L,
            videoFrame0MonoUs = 10_000_000L,
        )
        assertEquals(250_000L, clamped)

        val p0 = RecordingMath.computeSyncedAudioRelPtsUs(64_000L, 64_000L, offset, -1L)
        val p1 = RecordingMath.computeSyncedAudioRelPtsUs(85_333L, 64_000L, offset, p0)
        assertEquals(12_000L, p0)
        assertEquals(33_333L, p1)
    }

    @Test
    fun monotonicRelativePtsUs_preventsBackwardOrDuplicateTimestamps() {
        assertEquals(0L, RecordingMath.monotonicRelativePtsUs(1_000L, 1_000L, -1L))
        assertEquals(1_000L, RecordingMath.monotonicRelativePtsUs(2_000L, 1_000L, 0L))
        assertEquals(1_001L, RecordingMath.monotonicRelativePtsUs(1_500L, 1_000L, 1_000L))
    }

    @Test
    fun chooseAudioTimebaseUseBoottime_matchesVideoFrameClock() {
        assertTrue(
            RecordingMath.chooseAudioTimebaseUseBoottime(
                timestampSourceRealtime = false,
                sampleVideoPtsUs = 500_000_000L,
                elapsedRealtimeUs = 500_010_000L,
                uptimeMonotonicUs = 100_000_000L,
            )
        )
        assertFalse(
            RecordingMath.chooseAudioTimebaseUseBoottime(
                timestampSourceRealtime = true,
                sampleVideoPtsUs = 100_005_000L,
                elapsedRealtimeUs = 500_000_000L,
                uptimeMonotonicUs = 100_000_000L,
            )
        )
    }
}
