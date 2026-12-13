package com.example.logcam

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.logcam.bridge.CameraChannelHandler
import com.example.logcam.camera.CameraController
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

class MainActivity : FlutterActivity() {
    private var cameraController: CameraController? = null
    private var channelHandler: CameraChannelHandler? = null
    private var displayManager: DisplayManager? = null
    private var lastReportedRotation: Int = -1

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            val rotation = currentDisplayRotationDegrees()
            if (rotation != lastReportedRotation) {
                lastReportedRotation = rotation
                cameraController?.notifyDisplayRotationChanged()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersiveMode()
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        lastReportedRotation = currentDisplayRotationDegrees()

        var handlerRef: CameraChannelHandler? = null
        val controller = CameraController(
            context = applicationContext,
            textureRegistry = flutterEngine.renderer,
            displayRotationProvider = { currentDisplayRotationDegrees() },
            eventEmitter = { event -> handlerRef?.emitEvent(event) },
        )
        val handler = CameraChannelHandler(
            messenger = flutterEngine.dartExecutor.binaryMessenger,
            controller = controller,
        )
        handlerRef = handler
        cameraController = controller
        channelHandler = handler

        displayManager = (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.also {
            it.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveMode()
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveMode()
        cameraController?.resumePreview(null)
    }

    override fun onPause() {
        cameraController?.pausePreview(null)
        super.onPause()
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        displayManager?.unregisterDisplayListener(displayListener)
        displayManager = null
        channelHandler?.release()
        channelHandler = null
        cameraController?.dispose()
        cameraController = null
        super.cleanUpFlutterEngine(flutterEngine)
    }

    private fun currentDisplayRotationDegrees(): Int {
        val surfaceRotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_90
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
        return when (surfaceRotation) {
            Surface.ROTATION_0 -> 0
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 90
        }
    }

    private fun applyImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
