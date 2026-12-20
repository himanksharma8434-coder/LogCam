package com.example.logcam.data.camera

import com.example.logcam.domain.model.ActiveArrayBounds
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

data class ZoomWheelTick(
    val ratio: Float,
    val isMajor: Boolean,
    val label: String?,
)

object ZoomHelper {
    const val ZOOM_1X = 1.0f
    const val ZOOM_2X = 2.0f
    const val DEFAULT_ANIMATION_DURATION_MS = 300L
    const val ANIMATION_FRAME_INTERVAL_MS = 16L
    const val MANUAL_CHASE_ALPHA = 0.55f
    private const val CHASE_SNAP_EPSILON = 0.003f
    private const val TELEPHOTO_FOCAL_RATIO_THRESHOLD = 1.6f

    fun easeInOutCubic(fraction: Float): Float {
        val t = fraction.coerceIn(0f, 1f)
        return if (t < 0.5f) {
            4f * t * t * t
        } else {
            val inv = -2f * t + 2f
            1f - (inv * inv * inv) / 2f
        }
    }

    /**
     * Interpolates multiplicatively along an ease-in-out cubic curve so zoom magnification feels
     * uniform per frame across 1x <-> 2x transitions.
     */
    fun interpolateZoomRatio(
        startRatio: Float,
        targetRatio: Float,
        fraction: Float,
    ): Float {
        if (fraction <= 0f) return startRatio
        if (fraction >= 1f) return targetRatio
        val eased = easeInOutCubic(fraction)
        if (startRatio <= 0f || targetRatio <= 0f) {
            return startRatio + (targetRatio - startRatio) * eased
        }
        return (startRatio * (targetRatio / startRatio).toDouble().pow(eased.toDouble())).toFloat()
    }

    fun clampZoomRatio(
        zoomRatio: Float,
        range: ClosedFloatingPointRange<Float>,
    ): Float {
        val min = range.start
        val max = range.endInclusive.coerceAtLeast(min)
        if (!zoomRatio.isFinite()) return min.coerceAtLeast(ZOOM_1X).coerceIn(min, max)
        return zoomRatio.coerceIn(min, max)
    }

    /**
     * Exponential chase step used during continuous manual slider dragging / pinching so quantized
     * touch deltas stay silk-smooth without sluggish ease-in lag.
     */
    fun chaseZoomRatio(
        currentRatio: Float,
        targetRatio: Float,
        alpha: Float = MANUAL_CHASE_ALPHA,
    ): Float {
        if (abs(targetRatio - currentRatio) <= CHASE_SNAP_EPSILON) return targetRatio
        val factor = alpha.coerceIn(0f, 1f)
        if (currentRatio <= 0f || targetRatio <= 0f) {
            val linear = currentRatio + (targetRatio - currentRatio) * factor
            return if (abs(targetRatio - linear) <= CHASE_SNAP_EPSILON) targetRatio else linear
        }
        val next = (currentRatio * (targetRatio / currentRatio).toDouble().pow(factor.toDouble())).toFloat()
        return if (abs(targetRatio - next) <= CHASE_SNAP_EPSILON) targetRatio else next
    }

    /**
     * Logarithmic slider mapping so each fraction of slider travel gives uniform magnification
     * steps from 1.0x up to 6.0x (or device maximum).
     */
    fun sliderFractionToZoomRatio(
        fraction: Float,
        minZoom: Float,
        maxZoom: Float,
    ): Float {
        val safeMin = minZoom.coerceAtLeast(0.1f)
        val safeMax = maxZoom.coerceAtLeast(safeMin)
        if (safeMax <= safeMin) return safeMin
        val t = fraction.coerceIn(0f, 1f)
        return (safeMin * (safeMax / safeMin).toDouble().pow(t.toDouble())).toFloat()
            .coerceIn(safeMin, safeMax)
    }

    fun zoomRatioToSliderFraction(
        zoomRatio: Float,
        minZoom: Float,
        maxZoom: Float,
    ): Float {
        val safeMin = minZoom.coerceAtLeast(0.1f)
        val safeMax = maxZoom.coerceAtLeast(safeMin)
        if (safeMax <= safeMin) return 0f
        val clamped = zoomRatio.coerceIn(safeMin, safeMax)
        return (ln((clamped / safeMin).toDouble()) / ln((safeMax / safeMin).toDouble()))
            .toFloat()
            .coerceIn(0f, 1f)
    }

    fun quickZoomStops(
        maxManualZoom: Float,
        minZoom: Float = ZOOM_1X,
    ): List<Float> {
        val stops = mutableListOf<Float>()
        if (minZoom <= 0.85f) {
            stops.add(minZoom)
        }
        for (standard in listOf(1.0f, 2.0f, 3.0f, 4.0f, 6.0f)) {
            if (standard >= minZoom - 0.01f && standard <= maxManualZoom + 0.01f) {
                stops.add(standard)
            }
        }
        return stops
    }

    /**
     * Adjusts zoom ratio logarithmically from vertical wheel drag pixels ([dragDeltaPx] < 0 zooms in).
     */
    fun scrubZoomByDragDelta(
        currentZoom: Float,
        dragDeltaPx: Float,
        wheelSpanPx: Float,
        minZoom: Float,
        maxZoom: Float,
    ): Float {
        if (wheelSpanPx <= 1f || !dragDeltaPx.isFinite()) {
            return clampZoomRatio(currentZoom, minZoom..maxZoom)
        }
        val currentFraction = zoomRatioToSliderFraction(currentZoom, minZoom, maxZoom)
        val nextFraction = (currentFraction - dragDeltaPx / wheelSpanPx).coerceIn(0f, 1f)
        return sliderFractionToZoomRatio(nextFraction, minZoom, maxZoom)
    }

    fun buildZoomWheelTicks(
        minZoom: Float,
        maxZoom: Float,
    ): List<ZoomWheelTick> {
        val safeMin = minZoom.coerceAtLeast(0.1f)
        val safeMax = maxZoom.coerceAtLeast(safeMin)
        val ticks = mutableListOf<ZoomWheelTick>()

        if (safeMin <= 0.85f) {
            ticks.add(
                ZoomWheelTick(
                    ratio = safeMin,
                    isMajor = true,
                    label = String.format(java.util.Locale.US, "%.1fx", safeMin),
                ),
            )
            if (safeMin < 0.78f) {
                ticks.add(ZoomWheelTick(ratio = 0.8f, isMajor = false, label = null))
            }
        }

        val candidates = listOf(
            1.0f, 1.2f, 1.4f, 1.6f, 1.8f,
            2.0f, 2.5f, 3.0f, 3.5f, 4.0f, 4.5f, 5.0f, 5.5f, 6.0f,
        )
        for (value in candidates) {
            if (value < safeMin - 0.01f || value > safeMax + 0.01f) continue
            val roundedInt = value.roundToInt().toFloat()
            val isWhole = abs(value - roundedInt) < 0.01f
            ticks.add(
                ZoomWheelTick(
                    ratio = value.coerceIn(safeMin, safeMax),
                    isMajor = isWhole,
                    label = if (isWhole) "${value.roundToInt()}x" else null,
                ),
            )
        }
        return ticks
    }

    fun computeZoomCropBounds(
        activeArray: ActiveArrayBounds,
        zoomRatio: Float,
    ): ActiveArrayBounds {
        if (zoomRatio <= ZOOM_1X || activeArray.width <= 0 || activeArray.height <= 0) {
            return activeArray
        }
        val cropW = (activeArray.width / zoomRatio).roundToInt().coerceIn(2, activeArray.width)
        val cropH = (activeArray.height / zoomRatio).roundToInt().coerceIn(2, activeArray.height)
        val cropLeft = activeArray.left + (activeArray.width - cropW) / 2
        val cropTop = activeArray.top + (activeArray.height - cropH) / 2
        return ActiveArrayBounds(
            left = cropLeft,
            top = cropTop,
            width = cropW,
            height = cropH,
        )
    }

    /**
     * Under API 30+ CONTROL_ZOOM_RATIO, Camera2 already defines CONTROL_AF_REGIONS relative to the
     * post-zoomRatio field of view (scaled to activeArray bounds). Under legacy SCALER_CROP_REGION
     * zoom, metering taps must map onto the centered crop rectangle.
     */
    fun computeEffectiveAfBounds(
        activeArray: ActiveArrayBounds,
        zoomRatio: Float,
        usesControlZoomRatio: Boolean,
    ): ActiveArrayBounds {
        return if (usesControlZoomRatio) {
            activeArray
        } else {
            computeZoomCropBounds(activeArray, zoomRatio)
        }
    }

    fun computeOpticalEquivalentRatio(
        mainFocalLengthMm: Float?,
        candidateFocalLengthMm: Float?,
        mainSensorWidthMm: Float? = null,
        candidateSensorWidthMm: Float? = null,
    ): Float? {
        if (mainFocalLengthMm == null || candidateFocalLengthMm == null) return null
        if (mainFocalLengthMm <= 0f || candidateFocalLengthMm <= 0f) return null
        if (mainSensorWidthMm != null && candidateSensorWidthMm != null &&
            mainSensorWidthMm > 0f && candidateSensorWidthMm > 0f
        ) {
            val mainInvFov = mainFocalLengthMm / mainSensorWidthMm
            val candInvFov = candidateFocalLengthMm / candidateSensorWidthMm
            return candInvFov / mainInvFov
        }
        return candidateFocalLengthMm / mainFocalLengthMm
    }

    fun isOpticalTelephotoCandidate(
        mainFocalLengthMm: Float?,
        candidateFocalLengthMm: Float?,
        mainSensorWidthMm: Float? = null,
        candidateSensorWidthMm: Float? = null,
    ): Boolean {
        val ratio = computeOpticalEquivalentRatio(
            mainFocalLengthMm = mainFocalLengthMm,
            candidateFocalLengthMm = candidateFocalLengthMm,
            mainSensorWidthMm = mainSensorWidthMm,
            candidateSensorWidthMm = candidateSensorWidthMm,
        ) ?: return false
        return ratio >= TELEPHOTO_FOCAL_RATIO_THRESHOLD
    }
}
