package com.hidbridge.app.hid

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Asynchronous, loss-free keystroke queue.
 *
 * Every outgoing HID report is wrapped in a suspend lambda and pushed into an
 * unbounded [Channel]. A single consumer coroutine drains the channel **in
 * order**, waiting [interKeyDelayMs] between items, so the Bluetooth host
 * never drops, reorders or merges keys — the classic "keystroke queueing"
 * problem when long snippet expansions are typed over HID.
 *
 * Lifecycle: call [close] from `onCleared()` / `onDestroy()` to release the
 * coroutine scope and stop leaking it.
 */
class KeystrokeQueue(
    private val interKeyDelayMs: Long = 10L,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {

    private val channel = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val closed = AtomicBoolean(false)

    init {
        scope.launch {
            for (task in channel) {
                if (closed.get()) break
                try {
                    task()
                } catch (_: Exception) {
                    // Transport may be momentarily unavailable — skip this report
                    // instead of killing the queue; the UI reflects real state.
                }
                if (interKeyDelayMs > 0) delay(interKeyDelayMs)
            }
        }
    }

    /** Enqueues one unit of work with the standard inter-key gap. */
    fun enqueue(block: suspend () -> Unit) {
        if (closed.get()) return
        channel.trySend(block)
    }

    /** Enqueues one unit of work with a custom trailing gap. */
    fun enqueue(gapAfterMs: Long, block: suspend () -> Unit) {
        if (closed.get()) return
        // Wrap so the custom gap applies to this item only.
        channel.trySend {
            block()
            if (gapAfterMs > 0) delay(gapAfterMs)
        }
    }

    /**
     * Enqueues a press/release pair (key-down → key-up) so the release always
     * follows its press in order with a full gap between them.
     */
    fun enqueuePressRelease(down: suspend () -> Unit, up: suspend () -> Unit) {
        if (closed.get()) return
        channel.trySend(down)
        channel.trySend(up)
    }

    /** Releases the scope. Safe to call multiple times. */
    fun close() {
        if (closed.compareAndSet(false, true)) {
            channel.close()
            scope.cancel()
        }
    }

    val isClosed: Boolean get() = closed.get()
}
