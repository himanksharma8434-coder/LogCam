package com.example.logcam.data.camera

import com.example.logcam.domain.model.ActiveArrayBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class ZoomHelperTest {

    @Test
    fun easeInOutCubicIsSmoothMonotonicAndSymmetric() {
        assertEquals(0f, ZoomHelper.easeInOutCubic(-0.5f), 1e-6f)
        assertEquals(0f, ZoomHelper.easeInOutCubic(0f), 1e-6f)
        assertEquals(0.5f, ZoomHelper.easeInOutCubic(0.5f), 1e-6f)
        assertEquals(1f, ZoomHelper.easeInOutCubic(1f), 1e-6f)
        assertEquals(1f, ZoomHelper.easeInOutCubic(1.5f), 1e-6f)

        // Slow ease-in near 0 and slow ease-out near 1.
        val early = ZoomHelper.easeInOutCubic(0.1f)
        assertTrue(early in 0.001f..0.05f)
        assertEquals(1f - early, ZoomHelper.easeInOutCubic(0.9f), 1e-5f)
    }

    @Test
    fun interpolateZoomRatioFollowsGeometricEaseInOutCurve() {
        assertEquals(1.0f, ZoomHelper.interpolateZoomRatio(1.0f, 2.0f, 0f), 1e-6f)
        assertEquals(sqrt(2f), ZoomHelper.interpolateZoomRatio(1.0f, 2.0f, 0.5f), 1e-4f)
        assertEquals(2.0f, ZoomHelper.interpolateZoomRatio(1.0f, 2.0f, 1f), 1e-6f)

        // Reverse zoom 2x -> 1x passes smoothly through sqrt(2) at halfway.
        assertEquals(sqrt(2f), ZoomHelper.interpolateZoomRatio(2.0f, 1.0f, 0.5f), 1e-4f)
        assertEquals(1.0f, ZoomHelper.interpolateZoomRatio(2.0f, 1.0f, 1f), 1e-6f)
    }

    @Test
    fun clampZoomRatioRespectsRangeAndNonFiniteInputs() {
        val range = 1.0f..10.0f
        assertEquals(1.0f, ZoomHelper.clampZoomRatio(0.4f, range), 1e-6f)
        assertEquals(2.0f, ZoomHelper.clampZoomRatio(2.0f, range), 1e-6f)
        assertEquals(10.0f, ZoomHelper.clampZoomRatio(15.0f, range), 1e-6f)
        assertEquals(1.0f, ZoomHelper.clampZoomRatio(Float.NaN, range), 1e-6f)
    }

    @Test
    fun computeZoomCropBoundsCenters2xCropOnActiveArray() {
        val active = ActiveArrayBounds(left = 0, top = 0, width = 4080, height = 3072)
        assertEquals(active, ZoomHelper.computeZoomCropBounds(active, 1.0f))

        val crop2x = ZoomHelper.computeZoomCropBounds(active, 2.0f)
        assertEquals(1020, crop2x.left)
        assertEquals(768, crop2x.top)
        assertEquals(2040, crop2x.width)
        assertEquals(1536, crop2x.height)
    }

    @Test
    fun computeEffectiveAfBoundsFollowsControlZoomRatioContract() {
        val active = ActiveArrayBounds(left = 0, top = 0, width = 4080, height = 3072)
        assertEquals(active, ZoomHelper.computeEffectiveAfBounds(active, 2.0f, usesControlZoomRatio = true))

        val legacyCrop = ZoomHelper.computeEffectiveAfBounds(active, 2.0f, usesControlZoomRatio = false)
        assertEquals(2040, legacyCrop.width)
        assertEquals(1536, legacyCrop.height)
    }

    @Test
    fun opticalTelephotoDetectionAccountsForFocalLengthAndSensorCrop() {
        assertTrue(ZoomHelper.isOpticalTelephotoCandidate(5.56f, 11.12f))
        assertTrue(ZoomHelper.isOpticalTelephotoCandidate(5.56f, 9.0f))
        // Different sensor physical widths (e.g. 8.16mm @ 5.56mm vs 5.53mm @ 7.10mm => ~1.88x FOV)
        assertTrue(ZoomHelper.isOpticalTelephotoCandidate(5.56f, 7.10f, 8.16f, 5.53f))
        assertFalse(ZoomHelper.isOpticalTelephotoCandidate(5.56f, 1.64f, 8.16f, 3.6f))
        assertFalse(ZoomHelper.isOpticalTelephotoCandidate(null, 11.12f))
    }

    @Test
    fun logarithmicSliderRoundTripsUniformlyUpTo6x() {
        assertEquals(1.0f, ZoomHelper.sliderFractionToZoomRatio(0f, 1.0f, 6.0f), 1e-5f)
        assertEquals(sqrt(6.0f), ZoomHelper.sliderFractionToZoomRatio(0.5f, 1.0f, 6.0f), 1e-4f)
        assertEquals(6.0f, ZoomHelper.sliderFractionToZoomRatio(1f, 1.0f, 6.0f), 1e-5f)

        val roundTripFraction = ZoomHelper.zoomRatioToSliderFraction(2.5f, 1.0f, 6.0f)
        val roundTripRatio = ZoomHelper.sliderFractionToZoomRatio(roundTripFraction, 1.0f, 6.0f)
        assertEquals(2.5f, roundTripRatio, 1e-4f)
    }

    @Test
    fun chaseZoomRatioApproachesAndSnapsToTarget() {
        var current = 1.0f
        repeat(8) {
            current = ZoomHelper.chaseZoomRatio(current, 6.0f)
        }
        assertTrue(current in 5.8f..6.0f)
        assertEquals(6.0f, ZoomHelper.chaseZoomRatio(5.998f, 6.0f), 1e-6f)
    }

    @Test
    fun quickZoomStopsRespectCameraMaximumCap() {
        assertEquals(listOf(1.0f, 2.0f, 3.0f, 4.0f, 6.0f), ZoomHelper.quickZoomStops(6.0f))
        assertEquals(listOf(1.0f, 2.0f, 3.0f, 4.0f), ZoomHelper.quickZoomStops(4.0f))
        assertEquals(listOf(0.6f, 1.0f, 2.0f, 3.0f, 4.0f), ZoomHelper.quickZoomStops(4.0f, minZoom = 0.6f))
    }

    @Test
    fun scrubZoomByDragDeltaMovesLogarithmicallyAndClampsToBounds() {
        // Dragging upward half of wheelSpanPx goes from 1.0x to sqrt(6.0x).
        val halfUp = ZoomHelper.scrubZoomByDragDelta(
            currentZoom = 1.0f,
            dragDeltaPx = -200f,
            wheelSpanPx = 400f,
            minZoom = 1.0f,
            maxZoom = 6.0f,
        )
        assertEquals(sqrt(6.0f), halfUp, 1e-4f)

        // Dragging back downward by the same pixel delta returns smoothly to 1.0x.
        val backDown = ZoomHelper.scrubZoomByDragDelta(
            currentZoom = halfUp,
            dragDeltaPx = 200f,
            wheelSpanPx = 400f,
            minZoom = 1.0f,
            maxZoom = 6.0f,
        )
        assertEquals(1.0f, backDown, 1e-4f)

        // Overshooting up or down clamps cleanly to min..max.
        assertEquals(
            6.0f,
            ZoomHelper.scrubZoomByDragDelta(2.0f, dragDeltaPx = -1200f, wheelSpanPx = 400f, minZoom = 1.0f, maxZoom = 6.0f),
            1e-5f,
        )
        assertEquals(
            1.0f,
            ZoomHelper.scrubZoomByDragDelta(2.0f, dragDeltaPx = 1200f, wheelSpanPx = 400f, minZoom = 1.0f, maxZoom = 6.0f),
            1e-5f,
        )
    }

    @Test
    fun buildZoomWheelTicksIncludesExpectedStopsForNormalAndUltrawideRanges() {
        val standardTicks = ZoomHelper.buildZoomWheelTicks(minZoom = 1.0f, maxZoom = 6.0f)
        assertEquals(1.0f, standardTicks.first().ratio, 1e-4f)
        assertEquals(6.0f, standardTicks.last().ratio, 1e-4f)
        assertEquals(
            listOf("1x", "2x", "3x", "4x", "5x", "6x"),
            standardTicks.filter { it.isMajor }.mapNotNull { it.label },
        )

        val ultrawideTicks = ZoomHelper.buildZoomWheelTicks(minZoom = 0.6f, maxZoom = 4.0f)
        assertEquals(0.6f, ultrawideTicks.first().ratio, 1e-4f)
        assertEquals("0.6x", ultrawideTicks.first().label)
        assertTrue(ultrawideTicks.any { !it.isMajor && kotlin.math.abs(it.ratio - 0.8f) < 1e-4f })
        assertEquals(
            listOf("0.6x", "1x", "2x", "3x", "4x"),
            ultrawideTicks.filter { it.isMajor }.mapNotNull { it.label },
        )
    }
}
