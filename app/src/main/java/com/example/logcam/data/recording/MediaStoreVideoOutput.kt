package com.example.logcam.data.recording

import android.content.ContentValues
import android.content.Context
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import java.io.File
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
