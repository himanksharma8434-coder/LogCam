package com.example.logcam.presentation.viewmodel

import com.example.logcam.domain.model.ManualControls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualStopUtilsTest {

    @Test
    fun buildIsoStops_staysWithinRuntimeBoundsAndIncludesEndpoints() {
        val stops = ManualStopUtils.buildIsoStops(100..16000)
        assertEquals(100, stops.first())
        assertEquals(16000, stops.last())
        assertTrue(stops.contains(400))
        assertTrue(stops.contains(800))
        assertTrue(stops.zipWithNext().all { (a, b) -> a < b })
    }

    @Test
    fun buildShutterStops_includesOneSixtiethAndFormatsCleanly() {
        val stops = ManualStopUtils.buildShutterStops(100_000L..32_000_000_000L)
        assertTrue(stops.all { it in 100_000L..32_000_000_000L })

        val nearestIdx = ManualStopUtils.nearestIndexLong(
            stops,
            ManualControls.DEFAULT_SHUTTER_NS_30FPS,
        )
        assertEquals("1/60", ManualStopUtils.formatShutterNs(stops[nearestIdx]))
        assertEquals("1/100", ManualStopUtils.formatShutterNs(10_000_000L))
        assertEquals("1s", ManualStopUtils.formatShutterNs(1_000_000_000L))
    }

    @Test
    fun formatFocusDistance_formatsInfinityMetersAndCentimeters() {
        assertEquals("∞", ManualStopUtils.formatFocusDistance(0.0f))
        assertEquals("2.0m", ManualStopUtils.formatFocusDistance(0.5f))
        assertEquals("10cm", ManualStopUtils.formatFocusDistance(10.0f))
    }
}
