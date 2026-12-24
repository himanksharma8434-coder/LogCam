package com.example.logcam.data.recording

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.core.content.ContextCompat
import com.example.logcam.domain.model.AudioEncoderCapability
import com.example.logcam.domain.model.VideoCodec
import com.example.logcam.domain.model.VideoProfileCapability
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class RecordingPerfSnapshot(
    val encoderQueueDepth: Int = 0,
    val lastMuxerWriteMs: Float = 0f,
    val avgMuxerWriteMs: Float = 0f,
    val maxMuxerWriteMs: Float = 0f,
)

/**
 * Coordinates hardware HEVC video encoding, 48 kHz AAC audio capture/encoding,
 * and MediaMuxer writing on dedicated background threads.
 */
class VideoRecordingPipeline(
    private val context: Context,
    private val videoProfile: VideoProfileCapability,
    private val audioCapability: AudioEncoderCapability,
    private val timestampSourceRealtime: Boolean,
    private val orientationHintDegrees: Int,
    private val allowCompatibilityFallback: Boolean = false,
    private val onStorageLow: (String) -> Unit,
    private val onPipelineError: (String, String) -> Unit,
) {
    private data class PendingSample(
        val data: ByteArray,
        val ptsUs: Long,
        val flags: Int,
    )

    private var output: MediaStoreVideoOutput? = null
    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var inputSurface: Surface? = null

    private var videoThread: Thread? = null
    private var audioThread: Thread? = null

    private val running = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val lowStorageNotified = AtomicBoolean(false)
    private val terminalErrorNotified = AtomicBoolean(false)

    private val muxerLock = Any()
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false

    // Per-track PTS normalization so deep-sleep clock deltas (BOOTTIME vs MONOTONIC)
    // can never shift audio/video relative to each other.
    private var videoBasePtsUs: Long? = null
    private var videoFrame0MonoUs: Long? = null
    private var audioBasePtsUs: Long? = null
    private var audioStartOffsetUs: Long = 0L
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L
    private var writtenVideoFrames = 0
    private var writtenAudioFrames = 0

    // Single CLOCK_MONOTONIC anchor established on the first AudioRecord.read() chunk.
    private val audioAnchorMonoUs = AtomicLong(-1L)

    private val pendingVideoSamples = ArrayDeque<PendingSample>()
    private val pendingAudioSamples = ArrayDeque<PendingSample>()
    private val reusableMuxerBufferInfo = MediaCodec.BufferInfo()

    private val currentQueueDepth = AtomicInteger(0)
    private val lastMuxerWriteNs = AtomicLong(0L)
    private val maxMuxerWriteNs = AtomicLong(0L)
    private val totalMuxerWriteNs = AtomicLong(0L)
    private val muxerWriteCount = AtomicLong(0L)

    fun perfSnapshot(): RecordingPerfSnapshot {
        val count = muxerWriteCount.get()
        val avgNs = if (count > 0L) totalMuxerWriteNs.get().toDouble() / count.toDouble() else 0.0
        return RecordingPerfSnapshot(
            encoderQueueDepth = currentQueueDepth.get(),
            lastMuxerWriteMs = lastMuxerWriteNs.get() / 1_000_000f,
            avgMuxerWriteMs = (avgNs / 1_000_000.0).toFloat(),
            maxMuxerWriteMs = maxMuxerWriteNs.get() / 1_000_000f,
        )
    }

    val displayName: String?
        get() = output?.displayName

    @SuppressLint("MissingPermission")
    fun prepare(): Surface {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("Microphone permission is required to record audio.")
        }

        val mediaOutput = MediaStoreVideoOutput.create(context, orientationHintDegrees)
        output = mediaOutput

        try {
            val vCodec = configureVideoEncoder()
            val surface = vCodec.createInputSurface()
            videoCodec = vCodec
            inputSurface = surface

            val (record, channelCount) = createAudioRecord()
            audioRecord = record

            val aFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                audioCapability.sampleRateHz,
                channelCount,
            ).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, audioCapability.targetBitrateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            val aCodec = MediaCodec.createByCodecName(audioCapability.encoderName)
            aCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            audioCodec = aCodec

            return surface
        } catch (e: Exception) {
            releaseOnFailure()
            throw e
        }
    }

    private fun configureVideoEncoder(): MediaCodec {
        val strictFormat = buildVideoFormat(
            includeZeroBFrames = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            includeStrictExtras = true,
        )
        try {
            return MediaCodec.createByCodecName(videoProfile.encoderName).apply {
                configure(strictFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        } catch (strictError: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val noBFramesFormat = buildVideoFormat(
                    includeZeroBFrames = false,
                    includeStrictExtras = true,
                )
                try {
                    Log.w(TAG, "Retrying ${videoProfile.codec.label} configure without KEY_MAX_B_FRAMES: ${strictError.message}")
                    return MediaCodec.createByCodecName(videoProfile.encoderName).apply {
                        configure(noBFramesFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    }
                } catch (_: Exception) {
                }
            }

            if (!allowCompatibilityFallback) {
                throw StrictCodecConfigException(
                    "${videoProfile.encoderName} rejected strict ${videoProfile.codec.label} / BT.709 config: " +
                        (strictError.message ?: "unsupported encoder flags"),
                )
            }

            Log.w(TAG, "Retrying ${videoProfile.encoderName} with compatibility codec flags")
            val compatFormat = buildVideoFormat(
                includeZeroBFrames = false,
                includeStrictExtras = false,
            )
            return MediaCodec.createByCodecName(videoProfile.encoderName).apply {
                configure(compatFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
    }

    private fun buildVideoFormat(
        includeZeroBFrames: Boolean,
        includeStrictExtras: Boolean,
    ): MediaFormat {
        return MediaFormat.createVideoFormat(
            videoProfile.codec.mimeType,
            videoProfile.width,
            videoProfile.height,
        ).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, videoProfile.targetBitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, videoProfile.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (includeZeroBFrames && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
            if (includeStrictExtras) {
                if (videoProfile.supportsVbrBitrateMode) {
                    setInteger(
                        MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
                    )
                }
                if (videoProfile.supportsMainProfile8Bit) {
                    val profileLevel = when (videoProfile.codec) {
                        VideoCodec.HEVC -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
                        VideoCodec.H264 -> MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                    }
                    setInteger(MediaFormat.KEY_PROFILE, profileLevel)
                }
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }
        }
    }

    fun startEncoding() {
        val vCodec = videoCodec ?: error("Video codec not prepared")
        val aCodec = audioCodec ?: error("Audio codec not prepared")
        val aRecord = audioRecord ?: error("AudioRecord not prepared")

        running.set(true)
        stopRequested.set(false)
        audioAnchorMonoUs.set(-1L)

        vCodec.start()
        aCodec.start()
        aRecord.startRecording()

        videoThread = Thread(::runVideoDrainLoop, "LogCamVideoMuxThread").apply { start() }
        audioThread = Thread(::runAudioEncodeLoop, "LogCamAudioThread").apply { start() }
    }

    /**
     * Signals EOS to both encoders, drains remaining buffers, and finalizes the MP4 file.
     * Returns the saved display name if valid frames were muxed, or null if discarded.
     */
    fun stopAndFinalize(): String? {
        if (!running.get() && videoCodec == null) {
            return null
        }

        stopRequested.set(true)
        try {
            videoCodec?.signalEndOfInputStream()
        } catch (e: Exception) {
            Log.w(TAG, "signalEndOfInputStream failed: ${e.message}")
        }

        try {
            audioThread?.join(4_000L)
        } catch (_: InterruptedException) {
        }
        try {
            videoThread?.join(4_000L)
        } catch (_: InterruptedException) {
        }

        running.set(false)

        val savedName: String?
        val out = output
        var validClip = false

        synchronized(muxerLock) {
            if (muxerStarted && writtenVideoFrames > 0) {
                try {
                    out?.muxer?.stop()
                    validClip = true
                    Log.i(
                        TAG,
                        "Muxer stopped cleanly: videoFrames=$writtenVideoFrames audioFrames=$writtenAudioFrames " +
                            "lastVideoPtsUs=$lastVideoPtsUs lastAudioPtsUs=$lastAudioPtsUs",
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "MediaMuxer.stop() failed", e)
                    validClip = false
                }
            } else {
                Log.w(
                    TAG,
                    "Discarding incomplete clip: muxerStarted=$muxerStarted writtenVideoFrames=$writtenVideoFrames",
                )
            }
            try {
                out?.muxer?.release()
            } catch (_: Exception) {
            }
            pendingVideoSamples.clear()
            pendingAudioSamples.clear()
        }

        if (validClip && out != null) {
            out.finalizeSuccess()
            savedName = out.displayName
        } else {
            out?.discardIncomplete()
            savedName = null
        }
        output = null

        releaseCodecsAndAudio()
        return savedName
    }

    fun releaseOnFailure() {
        stopRequested.set(true)
        running.set(false)
        try {
            audioThread?.join(1_000L)
        } catch (_: Exception) {
        }
        try {
            videoThread?.join(1_000L)
        } catch (_: Exception) {
        }
        synchronized(muxerLock) {
            try {
                if (muxerStarted) {
                    output?.muxer?.stop()
                }
            } catch (_: Exception) {
            }
            try {
                output?.muxer?.release()
            } catch (_: Exception) {
            }
            pendingVideoSamples.clear()
            pendingAudioSamples.clear()
        }
        output?.discardIncomplete()
        output = null
        releaseCodecsAndAudio()
    }

    private fun runVideoDrainLoop() {
        val codec = videoCodec ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        var lastStorageCheckMs = SystemClock.elapsedRealtime()
        var stopDeadlineMs = 0L

        try {
            while (true) {
                val nowMs = SystemClock.elapsedRealtime()
                if (stopRequested.get() && stopDeadlineMs == 0L) {
                    stopDeadlineMs = nowMs + 2_500L
                }
                if (!stopRequested.get() && nowMs - lastStorageCheckMs >= 1_000L) {
                    lastStorageCheckMs = nowMs
                    val free = output?.availableStorageBytes() ?: Long.MAX_VALUE
                    if (free < RecordingMath.MIN_ACTIVE_FREE_BYTES &&
                        lowStorageNotified.compareAndSet(false, true)
                    ) {
                        onStorageLow("Storage almost full (${free / (1024 * 1024)} MB left). Stopping safely.")
                    }
                }

                val index = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (stopRequested.get() && nowMs >= stopDeadlineMs) {
                            break
                        }
                    }

                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        onVideoOutputFormatChanged(codec.outputFormat)
                    }

                    index >= 0 -> {
                        val outBuf = codec.getOutputBuffer(index)
                        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0

                        if (outBuf != null && bufferInfo.size > 0 && !isConfig) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            writeVideoSample(outBuf, bufferInfo)
                        }

                        codec.releaseOutputBuffer(index, false)
                        if (isEos) break
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Video drain failed", e)
            reportTerminalError("VIDEO_ENCODE_FAILED", e.message ?: "Video encoder error.")
        }
    }

    private fun runAudioEncodeLoop() {
        val codec = audioCodec ?: return
        val record = audioRecord ?: return
        val sampleRate = audioCapability.sampleRateHz
        val channelCount = record.channelCount.coerceAtLeast(1)
        val pcmChunkSize = 1024 * 2 * channelCount
        val pcmBytes = ByteArray(pcmChunkSize)
        var totalFramesRead = 0L
        var sentEos = false
        val outInfo = MediaCodec.BufferInfo()

        try {
            while (!stopRequested.get()) {
                val bytesRead = record.read(pcmBytes, 0, pcmBytes.size, AudioRecord.READ_BLOCKING)
                if (bytesRead > 0) {
                    val framesRead = bytesRead / (2 * channelCount)
                    val chunkStartFrame = totalFramesRead
                    totalFramesRead += framesRead

                    val ptsUs = RecordingMath.computeAudioSamplePtsUs(chunkStartFrame, sampleRate)
                    if (audioAnchorMonoUs.get() < 0L) {
                        val chunkDurationUs = RecordingMath.computeAudioSamplePtsUs(framesRead.toLong(), sampleRate)
                        val anchor = (System.nanoTime() / 1_000L) - ptsUs - chunkDurationUs
                        audioAnchorMonoUs.compareAndSet(-1L, anchor)
                    }

                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val toCopy = minOf(bytesRead, inBuf.remaining())
                            inBuf.put(pcmBytes, 0, toCopy)
                            codec.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                        }
                    }
                } else if (bytesRead < 0) {
                    reportTerminalError("AUDIO_READ_FAILED", "AudioRecord read error $bytesRead")
                    break
                }

                drainAudioOutput(codec, outInfo, waitForEos = false)
            }

            try {
                record.stop()
            } catch (_: Exception) {
            }

            val eosPtsUs = RecordingMath.computeAudioSamplePtsUs(totalFramesRead, sampleRate)
            for (attempt in 0 until 8) {
                drainAudioOutput(codec, outInfo, waitForEos = false)
                val inIdx = codec.dequeueInputBuffer(20_000L)
                if (inIdx >= 0) {
                    codec.queueInputBuffer(
                        inIdx,
                        0,
                        0,
                        eosPtsUs,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                    )
                    sentEos = true
                    break
                }
            }
            drainAudioOutput(codec, outInfo, waitForEos = sentEos)
        } catch (e: Exception) {
            Log.e(TAG, "Audio encode failed", e)
            reportTerminalError("AUDIO_ENCODE_FAILED", e.message ?: "Audio encoder error.")
        }
    }

    private fun drainAudioOutput(
        codec: MediaCodec,
        outInfo: MediaCodec.BufferInfo,
        waitForEos: Boolean,
    ) {
        val timeoutUs = if (waitForEos) 10_000L else 0L
        val deadlineMs = if (waitForEos) SystemClock.elapsedRealtime() + 2_000L else 0L
        while (true) {
            val outIdx = codec.dequeueOutputBuffer(outInfo, timeoutUs)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!waitForEos || SystemClock.elapsedRealtime() >= deadlineMs) break
                }

                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    onAudioOutputFormatChanged(codec.outputFormat)
                }

                outIdx >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    val isConfig = (outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val isEos = (outInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0

                    if (outBuf != null && outInfo.size > 0 && !isConfig) {
                        outBuf.position(outInfo.offset)
                        outBuf.limit(outInfo.offset + outInfo.size)
                        writeAudioSample(outBuf, outInfo)
                    }

                    codec.releaseOutputBuffer(outIdx, false)
                    if (isEos) break
                }

                else -> break
            }
        }
    }

    private fun onVideoOutputFormatChanged(format: MediaFormat) {
        synchronized(muxerLock) {
            if (videoTrackIndex >= 0) return
            val muxer = output?.muxer ?: return
            videoTrackIndex = muxer.addTrack(format)
            Log.i(TAG, "Added video track $videoTrackIndex ($format)")
            maybeStartMuxerLocked(muxer)
        }
    }

    private fun onAudioOutputFormatChanged(format: MediaFormat) {
        synchronized(muxerLock) {
            if (audioTrackIndex >= 0) return
            val muxer = output?.muxer ?: return
            audioTrackIndex = muxer.addTrack(format)
            Log.i(TAG, "Added audio track $audioTrackIndex ($format)")
            maybeStartMuxerLocked(muxer)
        }
    }

    private fun maybeStartMuxerLocked(muxer: android.media.MediaMuxer) {
        if (!muxerStarted && videoTrackIndex >= 0 && audioTrackIndex >= 0) {
            muxer.start()
            muxerStarted = true
            flushPendingSamplesLocked(muxer)
        }
    }

    private fun writeVideoSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(muxerLock) {
            if (videoBasePtsUs == null) {
                videoBasePtsUs = info.presentationTimeUs
                videoFrame0MonoUs = RecordingMath.estimateVideoFrame0MonoUs(
                    firstVideoCodecPtsUs = info.presentationTimeUs,
                    nowMonoUs = System.nanoTime() / 1_000L,
                    nowBootUs = SystemClock.elapsedRealtimeNanos() / 1_000L,
                    fps = videoProfile.fps,
                )
                Log.i(
                    TAG,
                    "Video frame0 latched: rawPtsUs=${info.presentationTimeUs} " +
                        "realtimeSource=$timestampSourceRealtime monoAnchor=$videoFrame0MonoUs",
                )
            }

            if (!muxerStarted) {
                val copy = ByteArray(info.size)
                buffer.get(copy)
                pendingVideoSamples.addLast(PendingSample(copy, info.presentationTimeUs, info.flags))
                currentQueueDepth.set(pendingVideoSamples.size + pendingAudioSamples.size)
                return
            }

            val muxer = output?.muxer ?: return
            flushPendingVideoLocked(muxer)
            flushPendingAudioLocked(muxer)
            writeVideoBufferLocked(muxer, buffer, info)
        }
    }

    private fun writeAudioSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(muxerLock) {
            if (!muxerStarted || videoFrame0MonoUs == null) {
                val copy = ByteArray(info.size)
                buffer.get(copy)
                if (pendingAudioSamples.size >= 100) {
                    pendingAudioSamples.removeFirst()
                }
                pendingAudioSamples.addLast(PendingSample(copy, info.presentationTimeUs, info.flags))
                currentQueueDepth.set(pendingVideoSamples.size + pendingAudioSamples.size)
                return
            }
            val muxer = output?.muxer ?: return
            flushPendingAudioLocked(muxer)
            writeAudioBufferLocked(muxer, buffer, info)
        }
    }

    private fun flushPendingSamplesLocked(muxer: android.media.MediaMuxer) {
        flushPendingVideoLocked(muxer)
        flushPendingAudioLocked(muxer)
    }

    private fun flushPendingVideoLocked(muxer: android.media.MediaMuxer) {
        val base = videoBasePtsUs ?: return
        while (pendingVideoSamples.isNotEmpty()) {
            val sample = pendingVideoSamples.removeFirst()
            val relPts = RecordingMath.monotonicRelativePtsUs(sample.ptsUs, base, lastVideoPtsUs)
            lastVideoPtsUs = relPts
            val bi = MediaCodec.BufferInfo().apply {
                set(0, sample.data.size, relPts, sanitizeMuxerFlags(sample.flags))
            }
            writeSampleSafely(muxer, videoTrackIndex, ByteBuffer.wrap(sample.data), bi)
            writtenVideoFrames++
            currentQueueDepth.set(pendingVideoSamples.size + pendingAudioSamples.size)
        }
    }

    private fun flushPendingAudioLocked(muxer: android.media.MediaMuxer) {
        val frame0MonoUs = videoFrame0MonoUs ?: return
        val anchor = audioAnchorMonoUs.get()
        while (pendingAudioSamples.isNotEmpty()) {
            val sample = pendingAudioSamples.removeFirst()
            val relPts = resolveSyncedAudioRelPtsLocked(sample.ptsUs, frame0MonoUs, anchor) ?: continue
            lastAudioPtsUs = relPts
            val bi = MediaCodec.BufferInfo().apply {
                set(0, sample.data.size, relPts, sanitizeMuxerFlags(sample.flags))
            }
            writeSampleSafely(muxer, audioTrackIndex, ByteBuffer.wrap(sample.data), bi)
            writtenAudioFrames++
            currentQueueDepth.set(pendingVideoSamples.size + pendingAudioSamples.size)
        }
    }

    private fun writeVideoBufferLocked(
        muxer: android.media.MediaMuxer,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
    ) {
        val base = videoBasePtsUs ?: return
        val relPts = RecordingMath.monotonicRelativePtsUs(
            info.presentationTimeUs,
            base,
            lastVideoPtsUs,
        )
        lastVideoPtsUs = relPts
        reusableMuxerBufferInfo.set(info.offset, info.size, relPts, sanitizeMuxerFlags(info.flags))
        writeSampleSafely(muxer, videoTrackIndex, buffer, reusableMuxerBufferInfo)
        writtenVideoFrames++
    }

    private fun writeAudioBufferLocked(
        muxer: android.media.MediaMuxer,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
    ) {
        val frame0MonoUs = videoFrame0MonoUs ?: return
        val anchor = audioAnchorMonoUs.get()
        val relPts = resolveSyncedAudioRelPtsLocked(info.presentationTimeUs, frame0MonoUs, anchor)
            ?: return
        lastAudioPtsUs = relPts
        reusableMuxerBufferInfo.set(info.offset, info.size, relPts, sanitizeMuxerFlags(info.flags))
        writeSampleSafely(muxer, audioTrackIndex, buffer, reusableMuxerBufferInfo)
        writtenAudioFrames++
    }

    private fun resolveSyncedAudioRelPtsLocked(
        rawAudioPtsUs: Long,
        videoFrame0MonoUs: Long,
        audioAnchorMonoUs: Long,
    ): Long? {
        val sampleMonoUs = if (audioAnchorMonoUs >= 0L) {
            audioAnchorMonoUs + rawAudioPtsUs
        } else {
            videoFrame0MonoUs + rawAudioPtsUs
        }

        if (audioBasePtsUs == null) {
            if (sampleMonoUs < videoFrame0MonoUs - 21_333L) {
                return null
            }
            audioBasePtsUs = rawAudioPtsUs
            audioStartOffsetUs = RecordingMath.computeClampedAudioStartOffsetUs(
                firstKeptAudioMonoUs = sampleMonoUs,
                videoFrame0MonoUs = videoFrame0MonoUs,
            )
            Log.i(
                TAG,
                "Audio base latched: rawAudioPtsUs=$rawAudioPtsUs startOffsetUs=$audioStartOffsetUs",
            )
        }

        val base = audioBasePtsUs ?: rawAudioPtsUs
        return RecordingMath.computeSyncedAudioRelPtsUs(
            rawAudioPtsUs = rawAudioPtsUs,
            audioBasePtsUs = base,
            audioStartOffsetUs = audioStartOffsetUs,
            lastWrittenAudioPtsUs = lastAudioPtsUs,
        )
    }

    private fun sanitizeMuxerFlags(flags: Int): Int =
        flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()

    private fun writeSampleSafely(
        muxer: android.media.MediaMuxer,
        trackIndex: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
    ) {
        val startNs = SystemClock.elapsedRealtimeNanos()
        try {
            muxer.writeSampleData(trackIndex, buffer, info)
        } catch (e: Exception) {
            if (lowStorageNotified.compareAndSet(false, true)) {
                onStorageLow("Storage write failed (${e.message ?: "disk full"}). Stopping safely.")
            }
        } finally {
            val dt = (SystemClock.elapsedRealtimeNanos() - startNs).coerceAtLeast(0L)
            lastMuxerWriteNs.set(dt)
            totalMuxerWriteNs.addAndGet(dt)
            muxerWriteCount.incrementAndGet()
            var prev = maxMuxerWriteNs.get()
            while (dt > prev && !maxMuxerWriteNs.compareAndSet(prev, dt)) {
                prev = maxMuxerWriteNs.get()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): Pair<AudioRecord, Int> {
        val sampleRate = audioCapability.sampleRateHz
        val candidateChannels = if (audioCapability.maxInputChannelCount >= 2) {
            listOf(
                AudioFormat.CHANNEL_IN_STEREO to 2,
                AudioFormat.CHANNEL_IN_MONO to 1,
            )
        } else {
            listOf(AudioFormat.CHANNEL_IN_MONO to 1)
        }

        val sources = if (allowCompatibilityFallback) {
            listOf(MediaRecorder.AudioSource.CAMCORDER, MediaRecorder.AudioSource.MIC)
        } else {
            listOf(MediaRecorder.AudioSource.CAMCORDER)
        }

        for (source in sources) {
            for ((channelMask, count) in candidateChannels) {
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                if (minBuf <= 0) continue

                val bufferSize = maxOf(minBuf * 4, 8192 * count * 2)
                val record = AudioRecord(
                    source,
                    sampleRate,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
                if (record.state == AudioRecord.STATE_INITIALIZED) {
                    return record to count
                }
                record.release()
            }
        }

        if (!allowCompatibilityFallback) {
            throw StrictCodecConfigException(
                "CAMCORDER microphone source failed to initialize at $sampleRate Hz; compatibility MIC source is available.",
            )
        }
        throw IllegalStateException("Unable to initialize AudioRecord at $sampleRate Hz.")
    }

    private fun reportTerminalError(code: String, message: String) {
        if (terminalErrorNotified.compareAndSet(false, true)) {
            onPipelineError(code, message)
        }
    }

    private fun releaseCodecsAndAudio() {
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null

        try {
            videoCodec?.stop()
        } catch (_: Exception) {
        }
        try {
            videoCodec?.release()
        } catch (_: Exception) {
        }
        videoCodec = null

        try {
            audioCodec?.stop()
        } catch (_: Exception) {
        }
        try {
            audioCodec?.release()
        } catch (_: Exception) {
        }
        audioCodec = null

        try {
            inputSurface?.release()
        } catch (_: Exception) {
        }
        inputSurface = null
    }

    companion object {
        private const val TAG = "LogCamRecorder"
    }
}

class StrictCodecConfigException(message: String) : IllegalStateException(message)
