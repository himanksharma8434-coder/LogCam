package com.example.logcam.data.recording

import android.content.ContentValues
import android.content.Context
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.os.SystemClock
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MediaStoreVideoOutput private constructor(
    private val context: Context,
    val displayName: String,
    private val mediaStoreUri: Uri?,
    private val legacyFile: File?,
    private val pfd: ParcelFileDescriptor?,
    val muxer: MediaMuxer,
) {
    fun availableStorageBytes(): Long {
        return try {
            val path = legacyFile?.parentFile ?: Environment.getExternalStorageDirectory()
            StatFs(path.path).availableBytes
        } catch (_: Exception) {
            Long.MAX_VALUE
        }
    }

    fun finalizeSuccess() {
        try {
            pfd?.close()
        } catch (_: Exception) {
        }
        if (mediaStoreUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            context.contentResolver.update(mediaStoreUri, values, null, null)
        }
    }

    fun discardIncomplete() {
        try {
            pfd?.close()
        } catch (_: Exception) {
        }
        if (mediaStoreUri != null) {
            try {
                context.contentResolver.delete(mediaStoreUri, null, null)
            } catch (_: Exception) {
            }
        }
        if (legacyFile != null && legacyFile.exists()) {
            legacyFile.delete()
        }
    }

    companion object {
        fun create(context: Context, orientationHintDegrees: Int): MediaStoreVideoOutput {
            val freeBytes = try {
                StatFs(Environment.getExternalStorageDirectory().path).availableBytes
            } catch (_: Exception) {
                Long.MAX_VALUE
            }
            if (freeBytes < RecordingMath.MIN_START_FREE_BYTES) {
                throw InsufficientStorageException(
                    "Storage too low to start recording (${freeBytes / (1024 * 1024)} MB free)."
                )
            }

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "LogCam_$stamp.mp4"

            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(
                        MediaStore.Video.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_MOVIES}/LogCam",
                    )
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val collection =
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("Failed to create MediaStore video entry in Movies/LogCam.")
                val pfd = resolver.openFileDescriptor(uri, "rw")
                    ?: run {
                        resolver.delete(uri, null, null)
                        throw IllegalStateException("Failed to open MediaStore file descriptor.")
                    }
                val muxer = try {
                    MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                        setOrientationHint(orientationHintDegrees)
                    }
                } catch (e: Exception) {
                    pfd.close()
                    resolver.delete(uri, null, null)
                    throw e
                }
                MediaStoreVideoOutput(
                    context = context,
                    displayName = displayName,
                    mediaStoreUri = uri,
                    legacyFile = null,
                    pfd = pfd,
                    muxer = muxer,
                )
            } else {
                @Suppress("DEPRECATION")
                val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
                val logCamDir = File(moviesDir, "LogCam").apply { mkdirs() }
                val outFile = File(logCamDir, displayName)
                val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                    setOrientationHint(orientationHintDegrees)
                }
                MediaStoreVideoOutput(
                    context = context,
                    displayName = displayName,
                    mediaStoreUri = null,
                    legacyFile = outFile,
                    pfd = null,
                    muxer = muxer,
                )
            }
        }
    }
}

class InsufficientStorageException(message: String) : IllegalStateException(message)

object StorageSpeedMonitor {
    @Volatile
    private var cachedWriteBps: Long = -1L

    @Volatile
    private var cachedTimestampMs: Long = 0L

    private val lock = Any()

    /**
     * Measures sustained sequential write throughput once per 5 minutes (off the main thread)
     * so we can detect dangerously slow storage before dropping 4K frames.
     */
    fun measureSustainedWriteBpsCached(context: Context): Long {
        val nowMs = SystemClock.elapsedRealtime()
        val cached = cachedWriteBps
        if (cached > 0L && (nowMs - cachedTimestampMs) < 300_000L) {
            return cached
        }
        synchronized(lock) {
            val recheckNow = SystemClock.elapsedRealtime()
            if (cachedWriteBps > 0L && (recheckNow - cachedTimestampMs) < 300_000L) {
                return cachedWriteBps
            }
            val measured = measureWriteBpsUncached(context)
            if (measured > 0L) {
                cachedWriteBps = measured
                cachedTimestampMs = SystemClock.elapsedRealtime()
            }
            return measured
        }
    }

    private fun measureWriteBpsUncached(context: Context): Long {
        val probeFile = File(context.cacheDir, ".logcam_write_probe.tmp")
        return try {
            val chunk = ByteArray(256 * 1024) { 0x5A }
            val totalBytes = 2L * 1024L * 1024L
            val startNs = SystemClock.elapsedRealtimeNanos()
            FileOutputStream(probeFile).use { fos ->
                repeat(8) {
                    fos.write(chunk)
                }
                fos.flush()
                fos.fd.sync()
            }
            val elapsedNs = (SystemClock.elapsedRealtimeNanos() - startNs).coerceAtLeast(1_000_000L)
            ((totalBytes * 8_000_000_000.0) / elapsedNs.toDouble()).toLong()
        } catch (_: Exception) {
            Long.MAX_VALUE
        } finally {
            try {
                if (probeFile.exists()) probeFile.delete()
            } catch (_: Exception) {
            }
        }
    }
}
