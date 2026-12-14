package com.example.logcam.data.camera

import android.hardware.camera2.params.TonemapCurve
import kotlin.math.ln
import kotlin.math.pow

/**
 * Shared 8-bit log-style transfer curve used by both Camera2 tonemapping and LUT export.
 *
 * For linear input x in [0, 1] and strength s in [0, 1]:
 *   srgb(x) = 12.92 * x                    if x <= 0.0031308
 *             1.055 * x^(1/2.4) - 0.055    otherwise
 *   log(x)  = ln(1 + 6 * x) / ln(7)
 *   y(x)    = (1 - s) * srgb(x) + s * log(x)
 */
object LogCurve {
    const val DEFAULT_STRENGTH: Float = 0.5f
    const val MAX_CURVE_POINTS: Int = 64

    private const val SRGB_THRESHOLD = 0.0031308
    private val LN_SEVEN = ln(7.0)

    /** Standard sRGB transfer function for linear input [x] in [0, 1]. */
    fun srgb(x: Float): Float {
        val clamped = x.toDouble().coerceIn(0.0, 1.0)
        val result = if (clamped <= SRGB_THRESHOLD) {
            12.92 * clamped
        } else {
            1.055 * clamped.pow(1.0 / 2.4) - 0.055
        }
        return result.toFloat().coerceIn(0f, 1f)
    }

    /** Logarithmic transfer component ln(1 + 6x) / ln(7) for linear input [x] in [0, 1]. */
    fun log(x: Float): Float {
        val clamped = x.toDouble().coerceIn(0.0, 1.0)
        val result = ln(1.0 + 6.0 * clamped) / LN_SEVEN
        return result.toFloat().coerceIn(0f, 1f)
    }

    /** Blended output y(x) = (1 - s) * srgb(x) + s * log(x) for linear [x] and [strength] in [0, 1]. */
    fun evaluate(x: Float, strength: Float): Float {
        val clampedX = x.toDouble().coerceIn(0.0, 1.0)
        val s = strength.toDouble().coerceIn(0.0, 1.0)
        val std = if (clampedX <= SRGB_THRESHOLD) {
            12.92 * clampedX
        } else {
            1.055 * clampedX.pow(1.0 / 2.4) - 0.055
        }
        val lg = ln(1.0 + 6.0 * clampedX) / LN_SEVEN
        val blended = (1.0 - s) * std + s * lg
        return blended.toFloat().coerceIn(0f, 1f)
    }

    /** Resolves point count capped at [MAX_CURVE_POINTS] and device [maxDevicePoints]. */
    fun resolvePointCount(maxDevicePoints: Int): Int {
        require(maxDevicePoints >= 2) {
            "TONEMAP_MAX_CURVE_POINTS must be at least 2, got $maxDevicePoints"
        }
        return minOf(MAX_CURVE_POINTS, maxDevicePoints)
    }

    /**
     * Generates interleaved [in0, out0, in1, out1, ...] curve points denser near black (x = t * t).
     */
    fun samplePoints(strength: Float, maxDevicePoints: Int): FloatArray {
        val count = resolvePointCount(maxDevicePoints)
        val clampedStrength = strength.coerceIn(0f, 1f)
        val points = FloatArray(count * 2)
        for (i in 0 until count) {
            val t = i.toDouble() / (count - 1).toDouble()
            val x = if (i == count - 1) 1f else (t * t).toFloat()
            points[i * 2] = x
            points[i * 2 + 1] = evaluate(x, clampedStrength)
        }
        return points
    }

    /** Builds a Camera2 [TonemapCurve] using identical R, G, and B curves. */
    fun toTonemapCurve(strength: Float, maxDevicePoints: Int): TonemapCurve {
        val points = samplePoints(strength, maxDevicePoints)
        return TonemapCurve(points, points, points)
    }
}
