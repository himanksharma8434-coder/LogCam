package com.example.logcam.data.local

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import com.example.logcam.domain.model.CameraFacing
import com.example.logcam.domain.model.CameraSettings
import com.example.logcam.domain.model.ExposureMode
import com.example.logcam.domain.model.FocusMode
import com.example.logcam.domain.model.ManualControls
import com.example.logcam.domain.model.VideoCodec
import com.example.logcam.domain.model.VideoProfileKey
import com.example.logcam.domain.model.WhiteBalanceMode

class LocalSettingsStorage(
    context: Context,
    private val writeExecutor: Executor = defaultWriteExecutor(),
) {
    private val prefs = context.getSharedPreferences("logcam_settings", Context.MODE_PRIVATE)
    private val pendingSettings = AtomicReference<CameraSettings?>(null)
    private val writeScheduled = AtomicBoolean(false)

    private val writeRunnable = Runnable {
        while (true) {
            writeScheduled.set(false)
            val snapshot = pendingSettings.getAndSet(null)
            if (snapshot != null) {
                writeSync(snapshot)
            }
            if (pendingSettings.get() == null || !writeScheduled.compareAndSet(false, true)) {
                break
            }
        }
    }

    fun load(): CameraSettings {
        val facing = CameraFacing.fromWire(prefs.getString(KEY_FACING, null))
        val logEnabled = prefs.getBoolean(KEY_LOG_ENABLED, true)
        val logStrength = prefs.getFloat(KEY_LOG_STRENGTH, CameraSettings.DEFAULT_STRENGTH)
            .coerceIn(0f, 1f)
        val zoomRatio = prefs.getFloat(KEY_ZOOM_RATIO, CameraSettings.DEFAULT_ZOOM_RATIO)
            .takeIf { it.isFinite() && it > 0f }
            ?: CameraSettings.DEFAULT_ZOOM_RATIO

        val videoProfile = VideoProfileKey(
            width = prefs.getInt(KEY_VIDEO_WIDTH, VideoProfileKey.UHD_4K_30.width),
            height = prefs.getInt(KEY_VIDEO_HEIGHT, VideoProfileKey.UHD_4K_30.height),
            fps = prefs.getInt(KEY_VIDEO_FPS, VideoProfileKey.UHD_4K_30.fps),
            codec = VideoCodec.fromWire(prefs.getString(KEY_VIDEO_CODEC, null)),
        )
        val allowCompatFallback = prefs.getBoolean(KEY_ALLOW_COMPAT_FALLBACK, false)

        val iso = if (prefs.contains(KEY_ISO)) prefs.getInt(KEY_ISO, ManualControls.DEFAULT_ISO) else null
        val loadedAe = ExposureMode.fromWire(prefs.getString(KEY_AE_MODE, null))
        val loadedWb = WhiteBalanceMode.fromWire(prefs.getString(KEY_AWB_MODE, null))
        val loadedAf = FocusMode.fromWire(prefs.getString(KEY_AF_MODE, null))

        // Do not start a cold launch stuck in transient LOCK mode; restore AUTO or explicit MANUAL.
        val manualControls = ManualControls(
            aeMode = if (loadedAe == ExposureMode.LOCK) ExposureMode.AUTO else loadedAe,
            evCompensationIndex = prefs.getInt(KEY_EV_COMP_INDEX, 0),
            iso = iso,
            exposureTimeNs = prefs.getLong(KEY_EXPOSURE_NS, ManualControls.DEFAULT_SHUTTER_NS_30FPS),
            awbMode = if (loadedWb == WhiteBalanceMode.LOCK) WhiteBalanceMode.AUTO else loadedWb,
            wbKelvin = prefs.getInt(KEY_WB_KELVIN, ManualControls.DEFAULT_KELVIN)
                .coerceIn(ManualControls.MIN_KELVIN, ManualControls.MAX_KELVIN),
            wbTint = prefs.getFloat(KEY_WB_TINT, 0f).coerceIn(-1f, 1f),
            afMode = if (loadedAf == FocusMode.LOCK) FocusMode.AUTO else loadedAf,
            focusDistance = prefs.getFloat(KEY_FOCUS_DISTANCE, 0f).coerceAtLeast(0f),
        )

        return CameraSettings(
            facing = facing,
            logEnabled = logEnabled,
            logStrength = logStrength,
            zoomRatio = zoomRatio,
            preferredVideoProfile = videoProfile,
            allowCompatibilityFallback = allowCompatFallback,
            manualControls = manualControls,
        )
    }

    fun save(settings: CameraSettings) {
        pendingSettings.set(settings)
        if (writeScheduled.compareAndSet(false, true)) {
            writeExecutor.execute(writeRunnable)
        }
    }

    private fun writeSync(settings: CameraSettings) {
        prefs.edit().apply {
            putString(KEY_FACING, settings.facing.wireValue)
            putBoolean(KEY_LOG_ENABLED, settings.logEnabled)
            putFloat(KEY_LOG_STRENGTH, settings.logStrength)
            putFloat(KEY_ZOOM_RATIO, settings.zoomRatio)
            putInt(KEY_VIDEO_WIDTH, settings.preferredVideoProfile.width)
            putInt(KEY_VIDEO_HEIGHT, settings.preferredVideoProfile.height)
            putInt(KEY_VIDEO_FPS, settings.preferredVideoProfile.fps)
            putString(KEY_VIDEO_CODEC, settings.preferredVideoProfile.codec.wireValue)
            putBoolean(KEY_ALLOW_COMPAT_FALLBACK, settings.allowCompatibilityFallback)
            putString(KEY_AE_MODE, settings.manualControls.aeMode.wireValue)
            putInt(KEY_EV_COMP_INDEX, settings.manualControls.evCompensationIndex)
            if (settings.manualControls.iso != null) {
                putInt(KEY_ISO, settings.manualControls.iso)
            } else {
                remove(KEY_ISO)
            }
            putLong(KEY_EXPOSURE_NS, settings.manualControls.exposureTimeNs)
            putString(KEY_AWB_MODE, settings.manualControls.awbMode.wireValue)
            putInt(KEY_WB_KELVIN, settings.manualControls.wbKelvin)
            putFloat(KEY_WB_TINT, settings.manualControls.wbTint)
            putString(KEY_AF_MODE, settings.manualControls.afMode.wireValue)
            putFloat(KEY_FOCUS_DISTANCE, settings.manualControls.focusDistance)
            commit()
        }
    }

    private companion object {
        fun defaultWriteExecutor(): Executor {
            val thread = HandlerThread(
                "LogCamSettingsWriter",
                Process.THREAD_PRIORITY_BACKGROUND,
            ).apply {
                isDaemon = true
                start()
            }
            val handler = Handler(thread.looper)
            return Executor { task -> handler.post(task) }
        }
        const val KEY_FACING = "facing"
        const val KEY_LOG_ENABLED = "log_enabled"
        const val KEY_LOG_STRENGTH = "log_strength"
        const val KEY_ZOOM_RATIO = "zoom_ratio"
        const val KEY_VIDEO_WIDTH = "video_width"
        const val KEY_VIDEO_HEIGHT = "video_height"
        const val KEY_VIDEO_FPS = "video_fps"
        const val KEY_VIDEO_CODEC = "video_codec"
        const val KEY_ALLOW_COMPAT_FALLBACK = "allow_compat_fallback"
        const val KEY_AE_MODE = "ae_mode"
        const val KEY_EV_COMP_INDEX = "ev_comp_index"
        const val KEY_ISO = "iso"
        const val KEY_EXPOSURE_NS = "exposure_ns"
        const val KEY_AWB_MODE = "awb_mode"
        const val KEY_WB_KELVIN = "wb_kelvin"
        const val KEY_WB_TINT = "wb_tint"
        const val KEY_AF_MODE = "af_mode"
        const val KEY_FOCUS_DISTANCE = "focus_distance"
    }
}
