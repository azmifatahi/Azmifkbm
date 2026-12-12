package com.hidbridge.app.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The queue is the heart of loss-free typing: every report must execute
 * exactly once, in FIFO order, even when hundreds are enqueued rapidly.
 */
class KeystrokeQueueTest {

    @Test
    fun preservesFifoOrderUnderBurst() {
        val queue = KeystrokeQueue(interKeyDelayMs = 1)
        val executed = Collections.synchronizedList(mutableListOf<Int>())
        val done = CountDownLatch(1)

        val total = 50
        repeat(total) { i -> queue.enqueue { executed.add(i) } }
        queue.enqueue { done.countDown() }

        assertTrue("queue stalled", done.await(10, TimeUnit.SECONDS))
        assertEquals((0 until total).toList(), executed.toList())
        queue.close()
    }

    @Test
    fun pressAndReleaseRunAdjacentAndOrdered() {
        val queue = KeystrokeQueue(interKeyDelayMs = 1)
        val events = Collections.synchronizedList(mutableListOf<String>())
        val done = CountDownLatch(1)

        queue.enqueuePressRelease(
            down = { events.add("down") },
            up = { events.add("up") }
        )
        queue.enqueue { events.add("after") }
        queue.enqueue { done.countDown() }

        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals(listOf("down", "up", "after"), events.toList())
        queue.close()
    }

    @Test
    fun failingTaskDoesNotKillTheQueue() {
        val queue = KeystrokeQueue(interKeyDelayMs = 1)
        val executed = Collections.synchronizedList(mutableListOf<Int>())
        val done = CountDownLatch(1)

        queue.enqueue { throw IllegalStateException("transport briefly down") }
        repeat(5) { i -> queue.enqueue { executed.add(i) } }
        queue.enqueue { done.countDown() }

        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals((0 until 5).toList(), executed.toList())
        queue.close()
    }

    @Test
    fun closeStopsAcceptingWork() {
        val queue = KeystrokeQueue(interKeyDelayMs = 1)
        queue.close()
        assertTrue(queue.isClosed)
        // Enqueue after close is a no-op (never throws).
        queue.enqueue { }
        queue.close() // idempotent
        assertTrue(queue.isClosed)
        assertFalse(!queue.isClosed)
    }
}
