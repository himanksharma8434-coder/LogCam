package com.example.logcam.data.recording

import android.media.MediaFormat
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Bounded, object-pooled single-producer/multi-producer to single-consumer queue decoupling
 * hardware MediaCodec drain loops from MediaMuxer disk writes.
 */
class PooledMuxerSampleQueue(
    private val maxQueueDepth: Int = 240,
    private val maxPoolSlotsPerTrack: Int = 72,
) {
    enum class Kind {
        VIDEO_FORMAT,
        AUDIO_FORMAT,
        VIDEO_SAMPLE,
        AUDIO_SAMPLE,
    }

    class Slot internal constructor(
        initialCapacity: Int,
        val isVideoBuffer: Boolean,
    ) {
        var kind: Kind = Kind.VIDEO_SAMPLE
        var format: MediaFormat? = null
        var ptsUs: Long = 0L
        var flags: Int = 0
        var size: Int = 0
        var dequeueMonoUs: Long = 0L
        var dequeueBootUs: Long = 0L
        var buffer: ByteBuffer = if (initialCapacity > 0) {
            ByteBuffer.allocateDirect(initialCapacity)
        } else {
            EMPTY_BUFFER
        }

        fun ensureCapacity(requiredBytes: Int): ByteBuffer {
            if (buffer.capacity() < requiredBytes) {
                val nextCap = maxOf(requiredBytes, maxOf(buffer.capacity() * 2, 4096))
                buffer = ByteBuffer.allocateDirect(nextCap)
            }
            buffer.clear()
            buffer.limit(requiredBytes)
            return buffer
        }

        fun resetForPool() {
            format = null
            ptsUs = 0L
            flags = 0
            size = 0
            dequeueMonoUs = 0L
            dequeueBootUs = 0L
            if (buffer.capacity() > 0) {
                buffer.clear()
            }
        }
    }

    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()
    private val notFull = lock.newCondition()

    private val pendingQueue = ArrayDeque<Slot>(64)
    private val videoFreePool = ArrayDeque<Slot>(maxPoolSlotsPerTrack)
    private val audioFreePool = ArrayDeque<Slot>(maxPoolSlotsPerTrack)

    @Volatile
    private var closed = false

    fun currentDepth(): Int = lock.withLock { pendingQueue.size }

    fun borrowVideoSlot(requiredBytes: Int): Slot {
        val slot = lock.withLock {
            if (videoFreePool.isNotEmpty()) {
                videoFreePool.removeLast()
            } else {
                null
            }
        } ?: Slot(maxOf(requiredBytes, 65_536), isVideoBuffer = true)
        slot.kind = Kind.VIDEO_SAMPLE
        slot.ensureCapacity(requiredBytes)
        return slot
    }

    fun borrowAudioSlot(requiredBytes: Int): Slot {
        val slot = lock.withLock {
            if (audioFreePool.isNotEmpty()) {
                audioFreePool.removeLast()
            } else {
                null
            }
        } ?: Slot(maxOf(requiredBytes, 4_096), isVideoBuffer = false)
        slot.kind = Kind.AUDIO_SAMPLE
        slot.ensureCapacity(requiredBytes)
        return slot
    }

    fun createFormatSlot(kind: Kind, format: MediaFormat): Slot {
        require(kind == Kind.VIDEO_FORMAT || kind == Kind.AUDIO_FORMAT)
        return Slot(initialCapacity = 0, isVideoBuffer = kind == Kind.VIDEO_FORMAT).apply {
            this.kind = kind
            this.format = format
        }
    }

    fun offer(slot: Slot, timeoutMs: Long): Boolean {
        var remainingNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(0L))
        lock.withLock {
            while (pendingQueue.size >= maxQueueDepth && !closed) {
                if (remainingNanos <= 0L) {
                    return false
                }
                remainingNanos = notFull.awaitNanos(remainingNanos)
            }
            if (closed) {
                returnToPoolLocked(slot)
                return false
            }
            pendingQueue.addLast(slot)
            notEmpty.signal()
            return true
        }
    }

    fun poll(timeoutMs: Long): Slot? {
        var remainingNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(0L))
        lock.withLock {
            while (pendingQueue.isEmpty() && !closed) {
                if (remainingNanos <= 0L) {
                    return null
                }
                remainingNanos = notEmpty.awaitNanos(remainingNanos)
            }
            if (pendingQueue.isEmpty()) {
                return null
            }
            val next = pendingQueue.removeFirst()
            notFull.signalAll()
            return next
        }
    }

    fun recycle(slot: Slot) {
        lock.withLock {
            returnToPoolLocked(slot)
        }
    }

    fun markClosed() {
        lock.withLock {
            closed = true
            notEmpty.signalAll()
            notFull.signalAll()
        }
    }

    fun clearAll() {
        lock.withLock {
            pendingQueue.clear()
            videoFreePool.clear()
            audioFreePool.clear()
            notFull.signalAll()
        }
    }

    private fun returnToPoolLocked(slot: Slot) {
        if (slot.kind == Kind.VIDEO_FORMAT || slot.kind == Kind.AUDIO_FORMAT) return
        slot.resetForPool()
        if (slot.isVideoBuffer) {
            if (videoFreePool.size < maxPoolSlotsPerTrack) {
                videoFreePool.addLast(slot)
            }
        } else {
            if (audioFreePool.size < maxPoolSlotsPerTrack) {
                audioFreePool.addLast(slot)
            }
        }
    }

    private companion object {
        val EMPTY_BUFFER: ByteBuffer = ByteBuffer.allocateDirect(0)
    }
}
