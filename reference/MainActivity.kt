// Setup: Android Studio > New Project > Empty Views Activity > Kotlin, package com.example.logcam
// Replace MainActivity.kt and AndroidManifest.xml with these files, then run on the phone.
// Exposure and white balance are still automatic in this step.
package com.example.logcam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.TonemapCurve
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.Toast
import kotlin.math.ln
import kotlin.math.pow

class MainActivity : Activity(), TextureView.SurfaceTextureListener {

    private lateinit var preview: TextureView
    private lateinit var toggle: Button
    private lateinit var manager: CameraManager
    private lateinit var cameraId: String
    private lateinit var info: CameraCharacteristics

    private val handler = Handler(Looper.getMainLooper())
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var surface: Surface? = null
    private var opening = false
    private var active = false
    private var logOn = true
    private var strength = 0.5f // 0 = standard gamma, 1 = full log

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        manager = getSystemService(CameraManager::class.java)
        cameraId = manager.cameraIdList.first {
            manager.getCameraCharacteristics(it)
                .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
        info = manager.getCameraCharacteristics(cameraId)

        preview = TextureView(this).also { it.surfaceTextureListener = this }
        toggle = Button(this).apply {
            text = "Log: on"
            setOnClickListener {
                logOn = !logOn
                text = if (logOn) "Log: on" else "Log: off"
                applySettings()
            }
        }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(
            toggle,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = 120 }
        )
        val slider = SeekBar(this).apply {
            max = 100
            progress = 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    strength = value / 100f
                    applySettings()
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) =
                    toast("Strength ${bar.progress}%")
            })
        }
        root.addView(
            slider,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
                .apply { bottomMargin = 300; leftMargin = 60; rightMargin = 60 }
        )
        setContentView(root)

        // Keep the 16:9 camera image from stretching in portrait
        root.post {
            val width = minOf(root.width, root.height * 9 / 16)
            preview.layoutParams = FrameLayout.LayoutParams(width, width * 16 / 9, Gravity.CENTER)
        }

        if (!hasPermission()) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    override fun onResume() {
        super.onResume()
        active = true
        openCamera()
    }

    override fun onPause() {
        active = false
        closeCamera()
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        if (hasPermission()) openCamera() else toast("Allow camera access in Settings")
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = openCamera()
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        closeCamera()
        return true
    }

    private fun hasPermission() =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (!active || opening || camera != null || !preview.isAvailable || !hasPermission()) return
        opening = true
        manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                opening = false
                if (!active) {
                    device.close()
                    return
                }
                camera = device
                startPreview(device)
            }

            override fun onDisconnected(device: CameraDevice) {
                opening = false
                device.close()
                camera = null
            }

            override fun onError(device: CameraDevice, error: Int) {
                onDisconnected(device)
                toast("Camera error $error")
            }
        }, handler)
    }

    @Suppress("DEPRECATION")
    private fun startPreview(device: CameraDevice) {
        val texture = preview.surfaceTexture ?: return
        texture.setDefaultBufferSize(1920, 1080)
        val target = Surface(texture).also { surface = it }

        device.createCaptureSession(listOf(target), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (camera !== device) return
                session = s
                applySettings()
            }

            override fun onConfigureFailed(s: CameraCaptureSession) = toast("Preview setup failed")
        }, handler)
    }

    private fun applySettings() {
        val device = camera ?: return
        val s = session ?: return
        val target = surface ?: return

        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        request.addTarget(target)

        if (logOn) {
            if (supports(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES,
                    CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)) {
                request.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
                request.set(CaptureRequest.TONEMAP_CURVE, logCurve())
            } else {
                toast("Custom tone curve not supported")
            }
            if (supports(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CameraMetadata.EDGE_MODE_OFF)) {
                request.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
            }
            if (supports(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
                    CameraMetadata.NOISE_REDUCTION_MODE_OFF)) {
                request.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
            }
        }

        s.setRepeatingRequest(request.build(), null, handler)
    }

    private fun supports(key: CameraCharacteristics.Key<IntArray>, mode: Int) =
        info.get(key)?.contains(mode) == true

    // Blend of standard sRGB gamma and ln(1 + 6x) / ln(7), set by the slider
    private fun logCurve(): TonemapCurve {
        val count = minOf(64, info.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 64)
        val points = FloatArray(count * 2)
        for (i in 0 until count) {
            val t = i.toFloat() / (count - 1)
            val x = t * t
            val standard = if (x <= 0.0031308f) 12.92f * x else 1.055f * x.pow(1f / 2.4f) - 0.055f
            val log = ln(1f + 6f * x) / ln(7f)
            points[i * 2] = x
            points[i * 2 + 1] = (standard + (log - standard) * strength).coerceIn(0f, 1f)
        }
        return TonemapCurve(points, points, points)
    }

    private fun closeCamera() {
        session?.close()
        session = null
        camera?.close()
        camera = null
        surface?.release()
        surface = null
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
