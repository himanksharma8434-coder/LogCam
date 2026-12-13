package com.example.logcam.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.util.Rational
import kotlin.math.abs

data class WhiteBalanceCalibration(
    val illuminant1Kelvin: Double?,
    val colorTransform1: DoubleArray?,
    val calibrationTransform1: DoubleArray?,
    val illuminant2Kelvin: Double?,
    val colorTransform2: DoubleArray?,
    val calibrationTransform2: DoubleArray?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WhiteBalanceCalibration) return false
        return illuminant1Kelvin == other.illuminant1Kelvin &&
            illuminant2Kelvin == other.illuminant2Kelvin &&
            colorTransform1.contentEqualsNullable(other.colorTransform1) &&
            calibrationTransform1.contentEqualsNullable(other.calibrationTransform1) &&
            colorTransform2.contentEqualsNullable(other.colorTransform2) &&
            calibrationTransform2.contentEqualsNullable(other.calibrationTransform2)
    }

    override fun hashCode(): Int = illuminant1Kelvin.hashCode() * 31 + illuminant2Kelvin.hashCode()

    companion object {
        fun fromCharacteristics(chars: CameraCharacteristics): WhiteBalanceCalibration {
            return WhiteBalanceCalibration(
                illuminant1Kelvin = illuminantToKelvin(chars.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1)),
                colorTransform1 = extractMatrix(chars.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1)),
                calibrationTransform1 = extractMatrix(chars.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1)),
                illuminant2Kelvin = illuminantToKelvin(chars.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)),
                colorTransform2 = extractMatrix(chars.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2)),
                calibrationTransform2 = extractMatrix(chars.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2)),
            )
        }

        private fun extractMatrix(transform: ColorSpaceTransform?): DoubleArray? {
            if (transform == null) return null
            val rationals = Array(9) { Rational(0, 1) }
            transform.copyElements(rationals, 0)
            return DoubleArray(9) { idx ->
                val r = rationals[idx]
                if (r.denominator == 0) 0.0 else r.toDouble()
            }
        }

        private fun illuminantToKelvin(illuminant: Int?): Double? = when (illuminant) {
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT -> 5500.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FLUORESCENT -> 4000.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_TUNGSTEN -> 2856.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FLASH -> 5500.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FINE_WEATHER -> 5500.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_CLOUDY_WEATHER -> 6500.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_SHADE -> 7500.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT_FLUORESCENT -> 6430.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAY_WHITE_FLUORESCENT -> 5000.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_COOL_WHITE_FLUORESCENT -> 4200.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_WHITE_FLUORESCENT -> 3450.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A -> 2856.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_B -> 4874.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_C -> 6774.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55 -> 5503.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D65 -> 6504.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D75 -> 7504.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50 -> 5003.0
            CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_ISO_STUDIO_TUNGSTEN -> 3200.0
            else -> null
        }

        private fun DoubleArray?.contentEqualsNullable(other: DoubleArray?): Boolean {
            if (this == null && other == null) return true
            if (this == null || other == null) return false
            return this.contentEquals(other)
        }
    }
}

/**
 * Pure math + Camera2 calibration helper for Kelvin <-> RGGB channel gains.
 */
object WhiteBalanceHelper {
    const val MIN_KELVIN = 2500
    const val MAX_KELVIN = 9500
    const val DEFAULT_KELVIN = 5600

    private val XYZ_TO_SRGB = doubleArrayOf(
        3.2404542, -1.5371385, -0.4985314,
        -0.9692660, 1.8760108, 0.0415560,
        0.0556434, -0.2040259, 1.0572252,
    )

    data class Gains(val red: Float, val greenEven: Float, val greenOdd: Float, val blue: Float) {
        fun toRggbChannelVector(): RggbChannelVector =
            RggbChannelVector(red, greenEven, greenOdd, blue)
    }

    /**
     * Converts CCT [kelvin] (and optional green/magenta [tint] in [-1, 1]) to normalized RGGB gains
     * using CameraCharacteristics calibration matrices when available.
     */
    fun kelvinToGains(
        kelvin: Int,
        calibration: WhiteBalanceCalibration? = null,
        tint: Float = 0f,
    ): Gains {
        val t = kelvin.coerceIn(MIN_KELVIN, MAX_KELVIN).toDouble()
        val xyz = kelvinToXyz(t)

        val sensorRgb = if (calibration != null) {
            val matrix = selectInterpolatedTransform(t, calibration)
            if (matrix != null) mul3x3Vec(matrix, xyz) else mul3x3Vec(XYZ_TO_SRGB, xyz)
        } else {
            mul3x3Vec(XYZ_TO_SRGB, xyz)
        }

        val r = sensorRgb[0].coerceAtLeast(1e-4)
        val g = sensorRgb[1].coerceAtLeast(1e-4)
        val b = sensorRgb[2].coerceAtLeast(1e-4)

        // Neutralizing gains invert the illuminant's sensor response, normalized so green = 1.0.
        val tintScale = (1.0 - tint.coerceIn(-1f, 1f) * 0.25).coerceIn(0.6, 1.4)
        val rGain = (g / r).coerceIn(0.4, 6.0)
        val gGain = tintScale
        val bGain = (g / b).coerceIn(0.4, 6.0)

        // Scale so minimum gain is >= 1.0 when possible or green stays anchored cleanly.
        val minVal = minOf(rGain, gGain, bGain)
        val norm = if (minVal < 1.0) 1.0 / minVal else 1.0

        return Gains(
            red = (rGain * norm).toFloat(),
            greenEven = (gGain * norm).toFloat(),
            greenOdd = (gGain * norm).toFloat(),
            blue = (bGain * norm).toFloat(),
        )
    }

    /** Rough inverse estimate from RGGB gains to Kelvin for readout display. */
    fun estimateKelvinFromGains(red: Float, green: Float, blue: Float): Int {
        if (red <= 0f || green <= 0f || blue <= 0f) return DEFAULT_KELVIN
        val ratio = (red / blue).toDouble()
        var bestK = DEFAULT_KELVIN
        var bestDiff = Double.MAX_VALUE
        var k = MIN_KELVIN
        while (k <= MAX_KELVIN) {
            val g = kelvinToGains(k)
            val diff = abs((g.red / g.blue).toDouble() - ratio)
            if (diff < bestDiff) {
                bestDiff = diff
                bestK = k
            }
            k += 100
        }
        return bestK
    }

    private fun kelvinToXyz(kelvin: Double): DoubleArray {
        val invT = 1000.0 / kelvin
        val x = if (kelvin <= 4000.0) {
            -0.2661239 * invT * invT * invT -
                0.2343589 * invT * invT +
                0.8776956 * invT +
                0.179910
        } else {
            -3.0258469 * invT * invT * invT +
                2.1070379 * invT * invT +
                0.2226347 * invT +
                0.240390
        }

        val y = if (kelvin <= 2222.0) {
            -1.1063814 * x * x * x - 1.34811020 * x * x + 2.18555832 * x - 0.20219683
        } else if (kelvin <= 4000.0) {
            -0.9549476 * x * x * x - 1.37418593 * x * x + 2.09137015 * x - 0.16748867
        } else {
            3.0817580 * x * x * x - 5.87338670 * x * x + 3.75112997 * x - 0.37001483
        }

        val safeY = y.coerceAtLeast(1e-4)
        return doubleArrayOf(x / safeY, 1.0, (1.0 - x - safeY) / safeY)
    }

    private fun selectInterpolatedTransform(
        kelvin: Double,
        cal: WhiteBalanceCalibration,
    ): DoubleArray? {
        val m1 = composeCalibratedTransform(cal.calibrationTransform1, cal.colorTransform1)
        val m2 = composeCalibratedTransform(cal.calibrationTransform2, cal.colorTransform2)
        val k1 = cal.illuminant1Kelvin
        val k2 = cal.illuminant2Kelvin

        if (m1 != null && m2 != null && k1 != null && k2 != null && abs(k1 - k2) > 10.0) {
            val inv1 = 1.0 / k1
            val inv2 = 1.0 / k2
            val invT = 1.0 / kelvin
            val alpha = ((invT - inv1) / (inv2 - inv1)).coerceIn(0.0, 1.0)
            return DoubleArray(9) { i -> m1[i] * (1.0 - alpha) + m2[i] * alpha }
        }
        return m1 ?: m2
    }

    private fun composeCalibratedTransform(
        calibration: DoubleArray?,
        colorTransform: DoubleArray?,
    ): DoubleArray? {
        if (colorTransform == null) return null
        if (calibration == null) return colorTransform
        return mul3x3(calibration, colorTransform)
    }

    private fun mul3x3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(9)
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                out[r * 3 + c] =
                    a[r * 3] * b[c] +
                    a[r * 3 + 1] * b[3 + c] +
                    a[r * 3 + 2] * b[6 + c]
            }
        }
        return out
    }

    private fun mul3x3Vec(m: DoubleArray, v: DoubleArray): DoubleArray = doubleArrayOf(
        m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
        m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
        m[6] * v[0] + m[7] * v[1] + m[8] * v[2],
    )
}
