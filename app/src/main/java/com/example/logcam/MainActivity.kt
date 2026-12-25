package com.example.logcam

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.FrameMetrics
import android.view.Surface
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.logcam.data.camera.Camera2Engine
import com.example.logcam.data.local.LocalSettingsStorage
import com.example.logcam.data.repository.CameraRepositoryImpl
import com.example.logcam.data.repository.SettingsRepositoryImpl
import com.example.logcam.presentation.ui.LogCamScreen
import com.example.logcam.presentation.ui.theme.LogCamTheme
import com.example.logcam.presentation.viewmodel.CameraViewModel
import com.example.logcam.presentation.viewmodel.PermissionState
import com.example.logcam.presentation.viewmodel.UiFrameMetricsTracker
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var displayManager: DisplayManager? = null
    private var lastRotationDegrees: Int = -1
    private var askedInitialPermissions = false
    private val uiFrameTracker = UiFrameMetricsTracker()
    private var frameMetricsListener: Window.OnFrameMetricsAvailableListener? = null
    private var lastUiPerfDispatchMs = 0L
    private var lastUiPerfLogMs = 0L

    private val cameraViewModel: CameraViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = applicationContext
                val engine = Camera2Engine(appContext)
                val storage = LocalSettingsStorage(appContext)
                return CameraViewModel(
                    cameraRepository = CameraRepositoryImpl(engine),
                    settingsRepository = SettingsRepositoryImpl(storage),
                ) as T
            }
        }
    }

    private val initialPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val camGranted = results[Manifest.permission.CAMERA] == true || hasPermission(Manifest.permission.CAMERA)
        val audioGranted =
            results[Manifest.permission.RECORD_AUDIO] == true || hasPermission(Manifest.permission.RECORD_AUDIO)

        cameraViewModel.onPermissionsUpdated(
            cameraPermission = resolvePermissionState(Manifest.permission.CAMERA, camGranted),
            audioPermission = resolvePermissionState(Manifest.permission.RECORD_AUDIO, audioGranted),
        )
    }

    private val audioPermissionForRecordLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val state = resolvePermissionState(Manifest.permission.RECORD_AUDIO, granted)
        cameraViewModel.onAudioPermissionResultForRecording(state)
        if (!granted) {
            cameraViewModel.surfaceAudioPermissionFailure(
                permanentlyDenied = state == PermissionState.PERMANENTLY_DENIED,
            )
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            val deg = currentDisplayRotationDegrees()
            if (deg != lastRotationDegrees) {
                lastRotationDegrees = deg
                cameraViewModel.onDisplayRotationChanged(deg)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersiveMode()

        lastRotationDegrees = currentDisplayRotationDegrees()
        cameraViewModel.onDisplayRotationChanged(lastRotationDegrees)

        displayManager = (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.also {
            it.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        }

        syncPermissionsOnLaunch()

        setContent {
            val uiState by cameraViewModel.uiState.collectAsStateWithLifecycle()
            LogCamTheme {
                LogCamScreen(
                    uiState = uiState,
                    viewModel = cameraViewModel,
                    onRequestCameraPermission = {
                        initialPermissionsLauncher.launch(
                            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
                        )
                    },
                    onRequestAudioPermissionForRecord = {
                        audioPermissionForRecordLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onOpenSettings = ::openAppSettings,
                    onSurfaceAvailable = cameraViewModel::onSurfaceAvailable,
                    onSurfaceDestroyed = cameraViewModel::onSurfaceDestroyed,
                )
            }
        }
        attachDebugFrameMetricsListener()
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveMode()
        val deg = currentDisplayRotationDegrees()
        if (deg != lastRotationDegrees) {
            lastRotationDegrees = deg
            cameraViewModel.onDisplayRotationChanged(deg)
        }
        val camGranted = hasPermission(Manifest.permission.CAMERA)
        val audioGranted = hasPermission(Manifest.permission.RECORD_AUDIO)
        if (camGranted) {
            val prevCam = cameraViewModel.uiState.value.permissionState
            cameraViewModel.onPermissionsUpdated(
                cameraPermission = PermissionState.GRANTED,
                audioPermission = if (audioGranted) {
                    PermissionState.GRANTED
                } else {
                    cameraViewModel.uiState.value.audioPermissionState
                },
            )
            if (prevCam == PermissionState.GRANTED) {
                cameraViewModel.onAppResumed()
            }
        }
    }

    override fun onPause() {
        cameraViewModel.onAppPaused()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveMode()
            val deg = currentDisplayRotationDegrees()
            if (deg != lastRotationDegrees) {
                lastRotationDegrees = deg
                cameraViewModel.onDisplayRotationChanged(deg)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val deg = currentDisplayRotationDegrees()
        if (deg != lastRotationDegrees) {
            lastRotationDegrees = deg
            cameraViewModel.onDisplayRotationChanged(deg)
        }
    }

    override fun onDestroy() {
        frameMetricsListener?.let { listener ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                window.removeOnFrameMetricsAvailableListener(listener)
            }
        }
        frameMetricsListener = null
        displayManager?.unregisterDisplayListener(displayListener)
        displayManager = null
        super.onDestroy()
    }

    private fun attachDebugFrameMetricsListener() {
        if (!BuildConfig.DEBUG || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val listener = Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
            val totalNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
            uiFrameTracker.recordFrameDurationNs(totalNs)
            val now = SystemClock.elapsedRealtime()
            if (now - lastUiPerfDispatchMs >= 500L) {
                lastUiPerfDispatchMs = now
                val stats = uiFrameTracker.snapshot()
                cameraViewModel.updateUiFrameStats(stats)
                if (now - lastUiPerfLogMs >= 2_000L) {
                    lastUiPerfLogMs = now
                    Log.i(
                        "LogCamUiPerf",
                        String.format(
                            Locale.US,
                            "avg=%.2fms p95=%.2fms slowPct=%.1f%% frames=%d",
                            stats.avgFrameMs,
                            stats.p95FrameMs,
                            stats.slowFramePct,
                            stats.totalFrames,
                        ),
                    )
                }
            }
        }
        frameMetricsListener = listener
        window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun syncPermissionsOnLaunch() {
        val camGranted = hasPermission(Manifest.permission.CAMERA)
        val audioGranted = hasPermission(Manifest.permission.RECORD_AUDIO)
        if (camGranted && audioGranted) {
            cameraViewModel.onPermissionsUpdated(
                cameraPermission = PermissionState.GRANTED,
                audioPermission = PermissionState.GRANTED,
            )
        } else if (!askedInitialPermissions) {
            askedInitialPermissions = true
            initialPermissionsLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
            )
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun resolvePermissionState(permission: String, granted: Boolean): PermissionState {
        if (granted) return PermissionState.GRANTED
        val rationale = shouldShowRequestPermissionRationale(permission)
        return if (rationale) PermissionState.DENIED else PermissionState.PERMANENTLY_DENIED
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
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
