package com.hidbridge.app.transport

import kotlinx.coroutines.flow.StateFlow

/** High-level connection state surfaced to the UI. */
enum class TransportState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED,
    ERROR
}

/** What kind of device we are talking to. */
enum class DeviceKind { LAPTOP, TV, UNKNOWN }

/** A remote target discovered or entered by the user. */
data class TransportTarget(
    val id: String,
    val name: String,
    val kind: DeviceKind,
    val address: String? = null,   // Bluetooth MAC
    val host: String? = null,      // IP for Wi-Fi mode
    val port: Int? = null          // service port for Wi-Fi mode
)

/**
 * Unified transport contract — every connection method (Bluetooth HID and
 * Wi-Fi zero-install) implements this single interface so the UI never
 * cares which pipe is active.
 */
interface InputTransportManager {

    val state: StateFlow<TransportState>
    val currentTarget: StateFlow<TransportTarget?>
    val statusMessage: StateFlow<String>

    /** Starts device discovery for the active mode. */
    suspend fun discover()

    /** Connects to [target]; idempotent. */
    suspend fun connect(target: TransportTarget)

    /** Tears the connection down safely. */
    fun disconnect()

    /** Releases every resource (sockets, receivers, proxies) on application teardown only. */
    fun release()

    // ----- reports (low level) -----
    suspend fun sendKeyboardReport(modifiers: Int, keyCodes: IntArray)
    suspend fun sendMouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int)
    suspend fun sendConsumerReport(bitMask: Int)

    // ----- convenience -----
    /** Queues [text] for loss-free ordered delivery (10 ms between reports). */
    fun sendText(text: String)

    /** Sends one press/release pair for a translated key stroke. */
    fun sendKeyStroke(usage: Int, shift: Boolean)
}
