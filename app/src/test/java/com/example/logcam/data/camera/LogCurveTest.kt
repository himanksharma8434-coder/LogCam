package com.example.logcam.data.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln
import kotlin.math.pow

class LogCurveTest {

    private val eps = 1e-5f

    @Test
    fun srgb_matchesPiecewiseDefinition() {
        assertEquals(0f, LogCurve.srgb(0f), eps)
        assertEquals(1f, LogCurve.srgb(1f), eps)
        assertEquals(12.92f * 0.002f, LogCurve.srgb(0.002f), eps)

        val expectedMid = (1.055 * 0.5.pow(1.0 / 2.4) - 0.055).toFloat()
        assertEquals(expectedMid, LogCurve.srgb(0.5f), eps)
    }

    @Test
    fun log_matchesLnFormula() {
        assertEquals(0f, LogCurve.log(0f), eps)
        assertEquals(1f, LogCurve.log(1f), eps)

        val x = 1f / 6f
        val expected = (ln(2.0) / ln(7.0)).toFloat()
        assertEquals(expected, LogCurve.log(x), eps)
    }

    @Test
    fun evaluate_blendsSrgbAndLogByStrength() {
        val x = 0.25f
        assertEquals(LogCurve.srgb(x), LogCurve.evaluate(x, 0f), eps)
        assertEquals(LogCurve.log(x), LogCurve.evaluate(x, 1f), eps)

        val expectedHalf = 0.5f * (LogCurve.srgb(x) + LogCurve.log(x))
        assertEquals(expectedHalf, LogCurve.evaluate(x, 0.5f), eps)
    }

    @Test
    fun samplePoints_capsAt64AndDenserNearBlack() {
        val points101 = LogCurve.samplePoints(strength = 0.5f, maxDevicePoints = 101)
        assertEquals(64 * 2, points101.size)

        val points32 = LogCurve.samplePoints(strength = 0.5f, maxDevicePoints = 32)
        assertEquals(32 * 2, points32.size)

        assertEquals(0f, points101[0], eps)
        assertEquals(0f, points101[1], eps)
        assertEquals(1f, points101[points101.size - 2], eps)
        assertEquals(1f, points101[points101.size - 1], eps)

        val expectedX1 = (1.0 / 63.0).let { it * it }.toFloat()
        assertEquals(expectedX1, points101[2], eps)
        assertTrue(points101[2] < 1f / 63f)

        for (i in 1 until 64) {
            val prevX = points101[(i - 1) * 2]
            val prevY = points101[(i - 1) * 2 + 1]
            val currX = points101[i * 2]
            val currY = points101[i * 2 + 1]
            assertTrue("x must strictly increase at $i", currX > prevX)
            assertTrue("y must strictly increase at $i", currY > prevY)
            assertEquals(LogCurve.evaluate(currX, 0.5f), currY, eps)
        }
    }

    @Test
    fun samplePoints_rejectsTooFewDevicePoints() {
        assertThrows(IllegalArgumentException::class.java) {
            LogCurve.samplePoints(0.5f, 1)
        }
    }

    @Test
    fun evaluate_clampsOutOfRangeInputsAndHandlesMinimumTwoPointCurve() {
        assertEquals(0f, LogCurve.evaluate(-0.5f, 0.5f), eps)
        assertEquals(1f, LogCurve.evaluate(1.8f, 0.5f), eps)
        assertEquals(LogCurve.srgb(0.3f), LogCurve.evaluate(0.3f, -2f), eps)
        assertEquals(LogCurve.log(0.3f), LogCurve.evaluate(0.3f, 3f), eps)

        val minCurve = LogCurve.samplePoints(strength = 0.7f, maxDevicePoints = 2)
        assertEquals(4, minCurve.size)
        assertEquals(0f, minCurve[0], eps)
        assertEquals(0f, minCurve[1], eps)
        assertEquals(1f, minCurve[2], eps)
        assertEquals(1f, minCurve[3], eps)
    }
}
