package com.example.logcam.data.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PooledMuxerSampleQueueTest {

    @Test
    fun `recycles and reuses video and audio sample slots with FIFO ordering`() {
        val queue = PooledMuxerSampleQueue(maxQueueDepth = 8, maxPoolSlotsPerTrack = 4)

        val v1 = queue.borrowVideoSlot(1024).apply {
            ptsUs = 100L
            size = 4
            buffer.put(byteArrayOf(1, 2, 3, 4))
            buffer.flip()
        }
        val a1 = queue.borrowAudioSlot(512).apply {
            ptsUs = 200L
            size = 2
            buffer.put(byteArrayOf(9, 8))
            buffer.flip()
        }
        assertTrue(queue.offer(v1, 100L))
        assertTrue(queue.offer(a1, 100L))
        assertEquals(2, queue.currentDepth())

        val polledV1 = queue.poll(100L)
        assertNotNull(polledV1)
        assertSame(v1, polledV1)
        assertEquals(100L, polledV1!!.ptsUs)
        queue.recycle(polledV1)

        val polledA1 = queue.poll(100L)
        assertNotNull(polledA1)
        assertSame(a1, polledA1)
        queue.recycle(polledA1!!)

        // Borrowing again returns the exact same pooled Slot instances cleanly reset.
        val v2 = queue.borrowVideoSlot(2048)
        val a2 = queue.borrowAudioSlot(256)
        assertSame(v1, v2)
        assertSame(a1, a2)
        assertTrue(v2.buffer.remaining() == 2048)
        assertTrue(a2.buffer.remaining() == 256)
    }

    @Test
    fun `enforces maxQueueDepth backpressure and drains remaining items after markClosed`() {
        val queue = PooledMuxerSampleQueue(maxQueueDepth = 2, maxPoolSlotsPerTrack = 2)
        val s1 = queue.borrowVideoSlot(16)
        val s2 = queue.borrowVideoSlot(16)
        val s3 = queue.borrowVideoSlot(16)

        assertTrue(queue.offer(s1, 10L))
        assertTrue(queue.offer(s2, 10L))
        assertFalse(queue.offer(s3, 10L))
        queue.recycle(s3)

        queue.markClosed()
        assertFalse(queue.offer(queue.borrowVideoSlot(16), 10L))
        assertSame(s1, queue.poll(10L))
        assertSame(s2, queue.poll(10L))
        assertNull(queue.poll(10L))
    }
}
