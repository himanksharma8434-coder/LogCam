package com.example.logcam.presentation.ui.components

import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.logcam.domain.model.CameraCapabilities
import com.example.logcam.domain.model.RecordingAspectRatio
import com.example.logcam.presentation.ui.theme.LogCamColors
import kotlin.math.roundToInt

object PreviewTransformCalculator {

    fun computeDisplayAspectRatio(
        previewWidth: Int,
        previewHeight: Int,
        sensorOrientation: Int,
        displayRotationDegrees: Int,
    ): Float {
        val safeW = previewWidth.coerceAtLeast(1).toFloat()
        val safeH = previewHeight.coerceAtLeast(1).toFloat()
        val sensorSwaps = sensorOrientation == 90 || sensorOrientation == 270
        val naturalAspect = if (sensorSwaps) safeH / safeW else safeW / safeH
        val displayOdd = (displayRotationDegrees == 90 || displayRotationDegrees == 270)
        return if (displayOdd) 1f / naturalAspect else naturalAspect
    }

    /**
     * Computes Camera2 TextureView transform matching SurfaceTexture upright orientation
     * (ROTATION_90 -> -90 deg, ROTATION_270 -> +90 deg) without stretching.
     */
    fun computeTextureMatrix(
        viewWidth: Int,
        viewHeight: Int,
        previewWidth: Int,
        previewHeight: Int,
        displayRotationDegrees: Int,
        sensorOrientation: Int = 90,
    ): Matrix {
        val matrix = Matrix()
        if (viewWidth <= 0 || viewHeight <= 0 || previewWidth <= 0 || previewHeight <= 0) {
            return matrix
        }

        val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        val bufferRect = RectF(0f, 0f, previewHeight.toFloat(), previewWidth.toFloat())
        val centerX = viewRect.centerX()
        val centerY = viewRect.centerY()

        when (displayRotationDegrees) {
            90, 270 -> {
                bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
                matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
                val scale = maxOf(
                    viewHeight.toFloat() / previewHeight.toFloat(),
                    viewWidth.toFloat() / previewWidth.toFloat(),
                )
                matrix.postScale(scale, scale, centerX, centerY)
                val angle = rotationAngleForDisplay(displayRotationDegrees, sensorOrientation)
                matrix.postRotate(angle, centerX, centerY)
            }

            180, 0 -> {
                val angle = rotationAngleForDisplay(displayRotationDegrees, sensorOrientation)
                if (angle != 0f) {
                    matrix.postRotate(angle, centerX, centerY)
                }
            }
        }
        return matrix
    }

    fun rotationAngleForDisplay(
        displayRotationDegrees: Int,
        sensorOrientation: Int = 90,
    ): Float = when (displayRotationDegrees) {
        90 -> -90f
        270 -> 90f
        180 -> if (sensorOrientation == 180) 0f else 180f
        else -> if (sensorOrientation == 180) 180f else 0f
    }

    fun surfaceRotationToDegrees(surfaceRotation: Int?): Int = when (surfaceRotation) {
        Surface.ROTATION_0 -> 0
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 90
    }
}

@Composable
fun CameraPreviewSurface(
    capabilities: CameraCapabilities?,
    recordingRatio: RecordingAspectRatio = RecordingAspectRatio.RATIO_16_9,
    displayRotationDegrees: Int,
    tapToFocusEnabled: Boolean,
    tapFocusNormalized: Pair<Float, Float>?,
    isTapFocusLocked: Boolean = false,
    afState: String = "",
    onTapToFocus: (Float, Float) -> Unit,
    pinchToZoomEnabled: Boolean = false,
    onPinchZoom: (Float) -> Unit = {},
    onSurfaceAvailable: (SurfaceTexture) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activePreviewSize = capabilities?.previewSizeFor(recordingRatio) ?: capabilities?.previewSize
    val previewW = activePreviewSize?.width ?: 1920
    val previewH = activePreviewSize?.height ?: 1080
    val sensorOrientation = capabilities?.sensorOrientation ?: 90

    val aspectRatio = PreviewTransformCalculator.computeDisplayAspectRatio(
        previewWidth = previewW,
        previewHeight = previewH,
        sensorOrientation = sensorOrientation,
        displayRotationDegrees = displayRotationDegrees,
    )

    var viewWidth by remember { mutableIntStateOf(0) }
    var viewHeight by remember { mutableIntStateOf(0) }

    val latestOnAvailable by rememberUpdatedState(onSurfaceAvailable)
    val latestOnDestroyed by rememberUpdatedState(onSurfaceDestroyed)
    val latestOnTapToFocus by rememberUpdatedState(onTapToFocus)
    val latestTapEnabled by rememberUpdatedState(tapToFocusEnabled)
    val latestOnPinchZoom by rememberUpdatedState(onPinchZoom)
    val latestPinchEnabled by rememberUpdatedState(pinchToZoomEnabled)
    val latestRotation by rememberUpdatedState(displayRotationDegrees)
    val latestSensorOrientation by rememberUpdatedState(sensorOrientation)
    val latestPreviewW by rememberUpdatedState(previewW)
    val latestPreviewH by rememberUpdatedState(previewH)

    class TransformTracker(var rotation: Int = -1, var sizeKey: Int = 0)
    val tracker = remember { TransformTracker() }

    fun computeSizeKey(w: Int, h: Int): Int =
        (w shl 16) xor h xor (latestPreviewW shl 8) xor latestPreviewH xor latestSensorOrientation

    fun applyTransform(tv: TextureView, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val propRot = latestRotation
        val liveRot = tv.display?.rotation?.let {
            PreviewTransformCalculator.surfaceRotationToDegrees(it)
        } ?: propRot
        val sizeKey = computeSizeKey(w, h)
        if (tracker.rotation == liveRot && tracker.sizeKey == sizeKey) return
        tracker.rotation = liveRot
        tracker.sizeKey = sizeKey
        val angle = PreviewTransformCalculator.rotationAngleForDisplay(liveRot, latestSensorOrientation)
        val matrix = PreviewTransformCalculator.computeTextureMatrix(
            viewWidth = w,
            viewHeight = h,
            previewWidth = latestPreviewW,
            previewHeight = latestPreviewH,
            displayRotationDegrees = liveRot,
            sensorOrientation = latestSensorOrientation,
        )
        Log.i(
            "LogCamPreview",
            "applyTransform view=${w}x${h} preview=${latestPreviewW}x${latestPreviewH} " +
                "propRot=$propRot liveRot=$liveRot angle=$angle",
        )
        tv.setTransform(matrix)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .aspectRatio(aspectRatio)
                .clipToBounds()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downPos = firstDown.position
                        var hadMultiTouch = false
                        var movedTooFar = false
                        var lastSinglePos: Offset = downPos
                        val slop = viewConfiguration.touchSlop

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                hadMultiTouch = true
                                if (latestPinchEnabled) {
                                    val zoomChange = event.calculateZoom()
                                    if (kotlin.math.abs(zoomChange - 1f) > 0.002f) {
                                        latestOnPinchZoom(zoomChange)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } else if (pressedCount == 1 && !hadMultiTouch) {
                                val change = event.changes.firstOrNull { it.id == firstDown.id } ?: event.changes.first()
                                lastSinglePos = change.position
                                if ((lastSinglePos - downPos).getDistance() > slop) {
                                    movedTooFar = true
                                }
                            }
                            if (pressedCount == 0) break
                        }

                        if (!hadMultiTouch && !movedTooFar && latestTapEnabled && size.width > 0 && size.height > 0) {
                            val nx = (lastSinglePos.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val ny = (lastSinglePos.y / size.height.toFloat()).coerceIn(0f, 1f)
                            latestOnTapToFocus(nx, ny)
                        }
                    }
                },
        ) {
            val density = LocalDensity.current
            val boxWpx = with(density) { maxWidth.toPx() }
            val boxHpx = with(density) { maxHeight.toPx() }

            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                st: SurfaceTexture,
                                w: Int,
                                h: Int,
                            ) {
                                viewWidth = w
                                viewHeight = h
                                applyTransform(this@apply, w, h)
                                latestOnAvailable(st)
                            }

                            override fun onSurfaceTextureSizeChanged(
                                st: SurfaceTexture,
                                w: Int,
                                h: Int,
                            ) {
                                viewWidth = w
                                viewHeight = h
                                applyTransform(this@apply, w, h)
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                                val currentRot = this@apply.display?.rotation?.let {
                                    PreviewTransformCalculator.surfaceRotationToDegrees(it)
                                } ?: latestRotation
                                val w = this@apply.width
                                val h = this@apply.height
                                val sizeKey = computeSizeKey(w, h)
                                if (w > 0 && h > 0 && (currentRot != tracker.rotation || sizeKey != tracker.sizeKey)) {
                                    applyTransform(this@apply, w, h)
                                }
                            }

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                latestOnDestroyed()
                                return true
                            }
                        }
                    }
                },
                update = { textureView ->
                    val w = if (textureView.width > 0) textureView.width else viewWidth
                    val h = if (textureView.height > 0) textureView.height else viewHeight
                    applyTransform(textureView, w, h)
                },
            )

            if (tapFocusNormalized != null && boxWpx > 0f && boxHpx > 0f) {
                val reticleColor by animateColorAsState(
                    targetValue = when {
                        isTapFocusLocked && afState == "FOCUSED" -> Color(0xFF34D399)
                        isTapFocusLocked -> LogCamColors.AmberBright
                        else -> LogCamColors.Amber
                    },
                    label = "afReticleColor",
                )
                val reticleScale by animateFloatAsState(
                    targetValue = if (afState == "SCANNING") 1.12f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                    label = "afReticleScale",
                )
                val reticlePx = with(density) { 56.dp.toPx() }
                val xPx = (tapFocusNormalized.first * boxWpx - reticlePx / 2f).roundToInt()
                val yPx = (tapFocusNormalized.second * boxHpx - reticlePx / 2f).roundToInt()
                Box(
                    modifier = Modifier
                        .offset { IntOffset(xPx, yPx) }
                        .size(56.dp)
                        .graphicsLayer {
                            scaleX = reticleScale
                            scaleY = reticleScale
                        }
                        .border(2.dp, reticleColor, RoundedCornerShape(8.dp)),
                )
            }
        }
    }
}
