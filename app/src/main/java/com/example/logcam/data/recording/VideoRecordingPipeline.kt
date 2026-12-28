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
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.core.content.ContextCompat
import com.example.logcam.domain.model.AudioEncoderCapability
import com.example.logcam.domain.model.VideoCodec
import com.example.logcam.domain.model.VideoProfileCapability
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
 * Coordinates hardware HEVC/H.264 video encoding, 48 kHz AAC audio capture/encoding,
 * and MediaMuxer disk writes on three separate threads connected by [PooledMuxerSampleQueue]
 * so encoder drain loops never wait on storage I/O and allocate zero per-frame sample objects.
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
    private var output: MediaStoreVideoOutput? = null
    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var inputSurface: Surface? = null

    private var videoThread: Thread? = null
    private var audioThread: Thread? = null
    private var muxerThread: Thread? = null

    private val running = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val muxerShutdownRequested = AtomicBoolean(false)
    private val lowStorageNotified = AtomicBoolean(false)
    private val terminalErrorNotified = AtomicBoolean(false)

    private val sampleQueue = PooledMuxerSampleQueue(maxQueueDepth = 240, maxPoolSlotsPerTrack = 72)

    // Muxer-thread exclusively owned state once muxerThread starts.
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var videoBasePtsUs: Long? = null
    private var videoFrame0MonoUs: Long? = null
    private var audioBasePtsUs: Long? = null
    private var audioStartOffsetUs: Long = 0L
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L
    private var writtenVideoFrames = 0
    private var writtenAudioFrames = 0
    private val deferredVideoSlots = ArrayDeque<PooledMuxerSampleQueue.Slot>(32)
    private val deferredAudioSlots = ArrayDeque<PooledMuxerSampleQueue.Slot>(32)
    private val reusableMuxerBufferInfo = MediaCodec.BufferInfo()

    // Single CLOCK_MONOTONIC anchor established on the first AudioRecord.read() chunk.
    private val audioAnchorMonoUs = AtomicLong(-1L)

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

            Log.i(
                TAG,
                "Prepared recording encoders: video=${videoProfile.encoderName} " +
                    "(${videoProfile.width}x${videoProfile.height}@${videoProfile.fps} " +
                    "${videoProfile.targetBitrateBps / 1_000_000}Mbps ${videoProfile.codec.label}), " +
                    "audio=${audioCapability.encoderName} (${audioCapability.sampleRateHz}Hz)",
            )

            return surface
        } catch (e: Exception) {
            releaseOnFailure()
            throw e
        }
    }

    private fun configureVideoEncoder(): MediaCodec {
        val strictFormat = buildVideoFormat(
            includeZeroBFrames = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            includeOperatingRate = true,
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
                    includeOperatingRate = true,
                    includeStrictExtras = true,
                )
                try {
                    Log.w(
                        TAG,
                        "Retrying ${videoProfile.codec.label} configure without KEY_MAX_B_FRAMES: ${strictError.message}",
                    )
                    return MediaCodec.createByCodecName(videoProfile.encoderName).apply {
                        configure(noBFramesFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    }
                } catch (_: Exception) {
                }
            }

            val noOpRateFormat = buildVideoFormat(
                includeZeroBFrames = false,
                includeOperatingRate = false,
                includeStrictExtras = true,
            )
            try {
                Log.w(TAG, "Retrying ${videoProfile.encoderName} without KEY_OPERATING_RATE")
                return MediaCodec.createByCodecName(videoProfile.encoderName).apply {
                    configure(noOpRateFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            } catch (_: Exception) {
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
                includeOperatingRate = false,
                includeStrictExtras = false,
            )
            return MediaCodec.createByCodecName(videoProfile.encoderName).apply {
                configure(compatFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
    }

    private fun buildVideoFormat(
        includeZeroBFrames: Boolean,
        includeOperatingRate: Boolean,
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
            if (includeOperatingRate) {
                setInteger(MediaFormat.KEY_OPERATING_RATE, videoProfile.fps)
            }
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
        muxerShutdownRequested.set(false)
        audioAnchorMonoUs.set(-1L)

        videoTrackIndex = -1
        audioTrackIndex = -1
        muxerStarted = false
        videoBasePtsUs = null
        videoFrame0MonoUs = null
        audioBasePtsUs = null
        audioStartOffsetUs = 0L
        lastVideoPtsUs = -1L
        lastAudioPtsUs = -1L
        writtenVideoFrames = 0
        writtenAudioFrames = 0
        currentQueueDepth.set(0)
        lastMuxerWriteNs.set(0L)
        maxMuxerWriteNs.set(0L)
        totalMuxerWriteNs.set(0L)
        muxerWriteCount.set(0L)

        vCodec.start()
        aCodec.start()
        aRecord.startRecording()

        muxerThread = Thread(::runMuxerWriteLoop, "LogCamMuxerWriterThread").apply { start() }
        videoThread = Thread(::runVideoDrainLoop, "LogCamVideoDrainThread").apply { start() }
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

        muxerShutdownRequested.set(true)
        sampleQueue.markClosed()

        try {
            muxerThread?.join(5_000L)
        } catch (_: InterruptedException) {
        }

        running.set(false)

        val savedName: String?
        val out = output
        var validClip = false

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

        clearDeferredSlots()
        sampleQueue.clearAll()

        if (validClip) {
            out?.finalizeSuccess()
            savedName = out?.displayName
        } else {
            out?.discardIncomplete()
            savedName = null
        }

        output = null
        releaseCodecsAndAudio()
        return savedName
    }

    fun releaseOnFailure() {
        running.set(false)
        stopRequested.set(true)
        muxerShutdownRequested.set(true)
        sampleQueue.markClosed()

        try {
            audioThread?.join(1_000L)
        } catch (_: InterruptedException) {
        }
        try {
            videoThread?.join(1_000L)
        } catch (_: InterruptedException) {
        }
        try {
            muxerThread?.join(1_500L)
        } catch (_: InterruptedException) {
        }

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
        clearDeferredSlots()
        sampleQueue.clearAll()
        output?.discardIncomplete()
        output = null
        releaseCodecsAndAudio()
    }

    private fun runVideoDrainLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        val codec = videoCodec ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        var stopDeadlineMs = 0L

        try {
            while (true) {
                val nowMs = SystemClock.elapsedRealtime()
                if (stopRequested.get() && stopDeadlineMs == 0L) {
                    stopDeadlineMs = nowMs + 2_500L
                }

                val index = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (stopRequested.get() && nowMs >= stopDeadlineMs) {
                            break
                        }
                    }

                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val fmtSlot = sampleQueue.createFormatSlot(
                            PooledMuxerSampleQueue.Kind.VIDEO_FORMAT,
                            codec.outputFormat,
                        )
                        sampleQueue.offer(fmtSlot, 1_500L)
                        currentQueueDepth.set(sampleQueue.currentDepth())
                    }

                    index >= 0 -> {
                        val outBuf = codec.getOutputBuffer(index)
                        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0

                        var slotToQueue: PooledMuxerSampleQueue.Slot? = null
                        if (outBuf != null && bufferInfo.size > 0 && !isConfig) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val slot = sampleQueue.borrowVideoSlot(bufferInfo.size)
                            slot.ptsUs = bufferInfo.presentationTimeUs
                            slot.flags = sanitizeMuxerFlags(bufferInfo.flags)
                            slot.size = bufferInfo.size
                            slot.dequeueMonoUs = System.nanoTime() / 1_000L
                            slot.dequeueBootUs = SystemClock.elapsedRealtimeNanos() / 1_000L
                            slot.buffer.put(outBuf)
                            slot.buffer.flip()
                            slotToQueue = slot
                        }

                        // Release encoder output buffer BEFORE touching the queue so Camera2
                        // never backs up waiting for MediaCodec surface slots.
                        codec.releaseOutputBuffer(index, false)

                        if (slotToQueue != null) {
                            if (!sampleQueue.offer(slotToQueue, 1_500L)) {
                                sampleQueue.recycle(slotToQueue)
                                if (!stopRequested.get() && lowStorageNotified.compareAndSet(false, true)) {
                                    onStorageLow("Storage write fell behind encoder bitrate. Stopping cleanly.")
                                }
                            } else {
                                currentQueueDepth.set(sampleQueue.currentDepth())
                            }
                        }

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
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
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
                } else if (bytesRead == 0) {
                    Thread.sleep(2L)
                } else {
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
                    val fmtSlot = sampleQueue.createFormatSlot(
                        PooledMuxerSampleQueue.Kind.AUDIO_FORMAT,
                        codec.outputFormat,
                    )
                    sampleQueue.offer(fmtSlot, 1_500L)
                    currentQueueDepth.set(sampleQueue.currentDepth())
                }

                outIdx >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    val isConfig = (outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val isEos = (outInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0

                    var slotToQueue: PooledMuxerSampleQueue.Slot? = null
                    if (outBuf != null && outInfo.size > 0 && !isConfig) {
                        outBuf.position(outInfo.offset)
                        outBuf.limit(outInfo.offset + outInfo.size)
                        val slot = sampleQueue.borrowAudioSlot(outInfo.size)
                        slot.ptsUs = outInfo.presentationTimeUs
                        slot.flags = sanitizeMuxerFlags(outInfo.flags)
                        slot.size = outInfo.size
                        slot.buffer.put(outBuf)
                        slot.buffer.flip()
                        slotToQueue = slot
                    }

                    codec.releaseOutputBuffer(outIdx, false)

                    if (slotToQueue != null) {
                        if (!sampleQueue.offer(slotToQueue, 1_500L)) {
                            sampleQueue.recycle(slotToQueue)
                        } else {
                            currentQueueDepth.set(sampleQueue.currentDepth())
                        }
                    }

                    if (isEos) break
                }

                else -> break
            }
        }
    }

    private fun runMuxerWriteLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        var lastStorageCheckMs = SystemClock.elapsedRealtime()

        try {
            while (true) {
                val nowMs = SystemClock.elapsedRealtime()
                if (!stopRequested.get() && nowMs - lastStorageCheckMs >= 1_000L) {
                    lastStorageCheckMs = nowMs
                    val free = output?.availableStorageBytes() ?: Long.MAX_VALUE
                    if (free < RecordingMath.MIN_ACTIVE_FREE_BYTES &&
                        lowStorageNotified.compareAndSet(false, true)
                    ) {
                        onStorageLow("Storage almost full (${free / (1024 * 1024)} MB left). Stopping safely.")
                    }
                }

                val slot = sampleQueue.poll(50L)
                currentQueueDepth.set(sampleQueue.currentDepth())

                if (slot == null) {
                    if (muxerShutdownRequested.get() && sampleQueue.currentDepth() == 0) {
                        break
                    }
                    continue
                }

                processMuxerSlot(slot)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Muxer writer loop failed", e)
            reportTerminalError("MUXER_WRITE_FAILED", e.message ?: "Muxer write error.")
        }
    }

    private fun processMuxerSlot(slot: PooledMuxerSampleQueue.Slot) {
        val muxer = output?.muxer
        if (muxer == null) {
            sampleQueue.recycle(slot)
            return
        }

        when (slot.kind) {
            PooledMuxerSampleQueue.Kind.VIDEO_FORMAT -> {
                if (videoTrackIndex < 0) {
                    val fmt = slot.format
                    if (fmt != null) {
                        videoTrackIndex = muxer.addTrack(fmt)
                        Log.i(TAG, "Added video track $videoTrackIndex ($fmt)")
                        maybeStartMuxer(muxer)
                    }
                }
                sampleQueue.recycle(slot)
            }

            PooledMuxerSampleQueue.Kind.AUDIO_FORMAT -> {
                if (audioTrackIndex < 0) {
                    val fmt = slot.format
                    if (fmt != null) {
                        audioTrackIndex = muxer.addTrack(fmt)
                        Log.i(TAG, "Added audio track $audioTrackIndex ($fmt)")
                        maybeStartMuxer(muxer)
                    }
                }
                sampleQueue.recycle(slot)
            }

            PooledMuxerSampleQueue.Kind.VIDEO_SAMPLE -> {
                if (videoBasePtsUs == null) {
                    videoBasePtsUs = slot.ptsUs
                    videoFrame0MonoUs = RecordingMath.estimateVideoFrame0MonoUs(
                        firstVideoCodecPtsUs = slot.ptsUs,
                        nowMonoUs = slot.dequeueMonoUs,
                        nowBootUs = slot.dequeueBootUs,
                        fps = videoProfile.fps,
                    )
                    Log.i(
                        TAG,
                        "Video frame0 latched: rawPtsUs=${slot.ptsUs} " +
                            "realtimeSource=$timestampSourceRealtime monoAnchor=$videoFrame0MonoUs",
                    )
                }

                if (!muxerStarted) {
                    deferredVideoSlots.addLast(slot)
                    return
                }

                flushDeferredVideo(muxer)
                flushDeferredAudio(muxer)
                writeVideoSlot(muxer, slot)
                sampleQueue.recycle(slot)
            }

            PooledMuxerSampleQueue.Kind.AUDIO_SAMPLE -> {
                if (!muxerStarted || videoFrame0MonoUs == null) {
                    if (deferredAudioSlots.size >= 100) {
                        val dropped = deferredAudioSlots.removeFirst()
                        sampleQueue.recycle(dropped)
                    }
                    deferredAudioSlots.addLast(slot)
                    return
                }

                flushDeferredAudio(muxer)
                writeAudioSlot(muxer, slot)
                sampleQueue.recycle(slot)
            }
        }
    }

    private fun maybeStartMuxer(muxer: MediaMuxer) {
        if (!muxerStarted && videoTrackIndex >= 0 && audioTrackIndex >= 0) {
            muxer.start()
            muxerStarted = true
            flushDeferredVideo(muxer)
            flushDeferredAudio(muxer)
        }
    }

    private fun flushDeferredVideo(muxer: MediaMuxer) {
        if (videoBasePtsUs == null) return
        while (deferredVideoSlots.isNotEmpty()) {
            val slot = deferredVideoSlots.removeFirst()
            writeVideoSlot(muxer, slot)
            sampleQueue.recycle(slot)
        }
    }

    private fun flushDeferredAudio(muxer: MediaMuxer) {
        if (videoFrame0MonoUs == null) return
        while (deferredAudioSlots.isNotEmpty()) {
            val slot = deferredAudioSlots.removeFirst()
            writeAudioSlot(muxer, slot)
            sampleQueue.recycle(slot)
        }
    }

    private fun writeVideoSlot(muxer: MediaMuxer, slot: PooledMuxerSampleQueue.Slot) {
        val base = videoBasePtsUs ?: return
        val relPts = RecordingMath.monotonicRelativePtsUs(slot.ptsUs, base, lastVideoPtsUs)
        lastVideoPtsUs = relPts
        reusableMuxerBufferInfo.set(0, slot.size, relPts, slot.flags)
        writeSampleSafely(muxer, videoTrackIndex, slot.buffer, reusableMuxerBufferInfo)
        writtenVideoFrames++
    }

    private fun writeAudioSlot(muxer: MediaMuxer, slot: PooledMuxerSampleQueue.Slot) {
        val frame0MonoUs = videoFrame0MonoUs ?: return
        val anchor = audioAnchorMonoUs.get()
        val relPts = resolveSyncedAudioRelPts(slot.ptsUs, frame0MonoUs, anchor) ?: return
        lastAudioPtsUs = relPts
        reusableMuxerBufferInfo.set(0, slot.size, relPts, slot.flags)
        writeSampleSafely(muxer, audioTrackIndex, slot.buffer, reusableMuxerBufferInfo)
        writtenAudioFrames++
    }

    private fun resolveSyncedAudioRelPts(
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

        val base = audioBasePtsUs ?: return null
        return RecordingMath.computeSyncedAudioRelPtsUs(
            rawAudioPtsUs = rawAudioPtsUs,
            audioBasePtsUs = base,
            audioStartOffsetUs = audioStartOffsetUs,
            lastWrittenAudioPtsUs = lastAudioPtsUs,
        )
    }

    private fun clearDeferredSlots() {
        while (deferredVideoSlots.isNotEmpty()) {
            sampleQueue.recycle(deferredVideoSlots.removeFirst())
        }
        while (deferredAudioSlots.isNotEmpty()) {
            sampleQueue.recycle(deferredAudioSlots.removeFirst())
        }
    }

    private fun sanitizeMuxerFlags(flags: Int): Int =
        flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()

    private fun writeSampleSafely(
        muxer: MediaMuxer,
        trackIndex: Int,
        buffer: java.nio.ByteBuffer,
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
