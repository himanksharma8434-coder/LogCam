package com.example.logcam.data.camera

import android.hardware.camera2.params.MeteringRectangle
import com.example.logcam.domain.model.ActiveArrayBounds

data class SensorMeteringBox(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    fun toMeteringRectangle(weight: Int = MeteringRectangle.METERING_WEIGHT_MAX): MeteringRectangle =
        MeteringRectangle(x, y, width, height, weight)
}

object MeteringGeometry {

    fun tapToSensorPoint(
        normX: Float,
        normY: Float,
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        isFrontCamera: Boolean,
    ): Pair<Float, Float> {
        val nx = normX.coerceIn(0f, 1f)
        val ny = normY.coerceIn(0f, 1f)

        val effX = if (isFrontCamera) 1f - nx else nx
        val normSensor = ((sensorOrientation % 360) + 360) % 360
        val normDisplay = ((displayRotationDegrees % 360) + 360) % 360

        val relativeAngle = if (isFrontCamera) {
            (normSensor + normDisplay) % 360
        } else {
            (normSensor - normDisplay + 360) % 360
        }

        return when (relativeAngle) {
            90 -> ny to (1f - effX)
            180 -> (1f - effX) to (1f - ny)
            270 -> (1f - ny) to effX
            else -> effX to ny
        }
    }

    fun computeAfMeteringBox(
        normX: Float,
        normY: Float,
        bounds: ActiveArrayBounds,
        sensorOrientation: Int,
        displayRotationDegrees: Int,
        isFrontCamera: Boolean,
        boxFraction: Float = 0.14f,
    ): SensorMeteringBox {
        val (sx, sy) = tapToSensorPoint(
            normX = normX,
            normY = normY,
            sensorOrientation = sensorOrientation,
            displayRotationDegrees = displayRotationDegrees,
            isFrontCamera = isFrontCamera,
        )

        val minDim = minOf(bounds.width, bounds.height).coerceAtLeast(16)
        val boxW = (minDim * boxFraction).toInt().coerceIn(16, bounds.width)
        val boxH = (minDim * boxFraction).toInt().coerceIn(16, bounds.height)

        val centerX = bounds.left + (sx * bounds.width).toInt()
        val centerY = bounds.top + (sy * bounds.height).toInt()

        val maxLeft = (bounds.left + bounds.width - boxW).coerceAtLeast(bounds.left)
        val maxTop = (bounds.top + bounds.height - boxH).coerceAtLeast(bounds.top)

        val left = (centerX - boxW / 2).coerceIn(bounds.left, maxLeft)
        val top = (centerY - boxH / 2).coerceIn(bounds.top, maxTop)

        return SensorMeteringBox(left, top, boxW, boxH)
    }
}
