package com.hidbridge.app.transport

import android.content.Context
import android.util.Log
import com.hidbridge.app.bridge.LocalBridgeServer
import com.hidbridge.app.hid.HidDescriptor
import com.hidbridge.app.wifi.AndroidTvRemoteClient
import com.hidbridge.app.wifi.TvDiscovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.hidbridge.app.R

/**
 * Wi-Fi **zero-install** transport with two personalities:
 *
 *  1. **Smart TV control** — discovers `_androidtvremote2._tcp` over mDNS and
 *     speaks Google's Android TV Remote v2 protocol (POLO PIN pairing on the
 *     first connection). Nothing is installed on the TV.
 *
 *  2. **Laptop bridge** — starts the embedded [LocalBridgeServer]; the laptop
 *     opens a plain browser page on `http://<phone-ip>:8765` (also zero
 *     install) and receives text/snippets with one-tap copy.
 *
 * HID reports are translated to the appropriate wire format for each
 * personality (TV keycodes / bridge payloads).
 */
class WifiZeroInstallTransport(
    private val context: Context,
    private val interKeyDelayMs: Long = 10L
) : InputTransportManager {

    companion object {
        private const val TAG = "WifiTransport"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private var discoveryJob: kotlinx.coroutines.Job? = null

    // TV-mode pointer: coalesce D-pad taps so gesture floods don't queue up
    // behind each other (every tap used to be one socket write per move event).
    private var pendingDpadX = 0
    private var pendingDpadY = 0
    private var dpadFlush: kotlinx.coroutines.Job? = null

    fun enqueueDpadMove(dx: Int, dy: Int) {
        synchronized(this) {
            pendingDpadX += dx
            pendingDpadY += dy
            if (dpadFlush?.isActive == true) return
            dpadFlush = scope.launch {
                while (true) {
                    kotlinx.coroutines.delay(50)
                    val (x, y) = synchronized(this@WifiZeroInstallTransport) {
                        val pair = Pair(pendingDpadX, pendingDpadY)
                        pendingDpadX = 0
                        pendingDpadY = 0
                        pair
                    }
                    if (x == 0 && y == 0) break
                    val keycode = when {
                        kotlin.math.abs(x) >= kotlin.math.abs(y) ->
                            if (x > 0) AndroidTvRemoteClient.Key.DPAD_RIGHT
                            else AndroidTvRemoteClient.Key.DPAD_LEFT
                        else ->
                            if (y > 0) AndroidTvRemoteClient.Key.DPAD_DOWN
                            else AndroidTvRemoteClient.Key.DPAD_UP
                    }
                    tvClient.sendKey(keycode)
                }
            }
        }
    }

    val tvClient = AndroidTvRemoteClient(context)
    val discovery = TvDiscovery(context)
    val bridge = LocalBridgeServer(context)

    private val _state = MutableStateFlow(TransportState.DISCONNECTED)
    private val _currentTarget = MutableStateFlow<TransportTarget?>(null)
    private val _statusMessage = MutableStateFlow(context.getString(R.string.status_disconnected))

    override val state: StateFlow<TransportState> = _state
    override val currentTarget: StateFlow<TransportTarget?> = _currentTarget
    override val statusMessage: StateFlow<String> = _statusMessage

    /** Exposed so the UI can drive the PIN dialog. */
    val pairingState: StateFlow<AndroidTvRemoteClient.SessionState> = tvClient.state
    val tvStatus: StateFlow<String> = tvClient.status

    enum class Mode { TV, BRIDGE }

    @Volatile
    var mode: Mode = Mode.TV

    init {
        // When the TV drops the socket, the client flips to DISCONNECTED but
        // this transport used to keep claiming CONNECTED — the remote then
        // looked alive while every key vanished. Mirror the client's death
        // here so the UI tells the truth and the ViewModel's auto-reconnect
        // (backoff) kicks in.
        scope.launch {
            tvClient.state.collect { s ->
                if (mode != Mode.TV) return@collect
                if (_state.value != TransportState.CONNECTED) return@collect
                if (s == AndroidTvRemoteClient.SessionState.DISCONNECTED ||
                    s == AndroidTvRemoteClient.SessionState.ERROR
                ) {
                    _statusMessage.value = context.getString(R.string.wf_02)
                    _state.value = TransportState.DISCONNECTED
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // InputTransportManager
    // ------------------------------------------------------------------

    override suspend fun discover() {
        discoveryJob?.cancel()
        if (_state.value != TransportState.CONNECTED) {
            _state.value = TransportState.SCANNING
            _statusMessage.value = context.getString(R.string.wf_03)
        }
        discovery.start()
        discoveryJob = scope.launch {
            delay(20_000)
            if (discovery.isDiscovering.value) stopDiscovery()
        }
    }

    fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        discovery.stop()
        if (_state.value == TransportState.SCANNING) {
            _state.value = TransportState.DISCONNECTED
            _statusMessage.value = context.getString(R.string.cn_19)
        }
    }

    override suspend fun connect(target: TransportTarget) = connectMutex.withLock {
        connectInternal(target)
    }

    private suspend fun connectInternal(target: TransportTarget) {
        _currentTarget.value = target
        val host = target.host ?: run {
            _state.value = TransportState.ERROR
            _statusMessage.value = context.getString(R.string.wf_04)
            return
        }

        if (target.host != "local" && target.kind != DeviceKind.LAPTOP) {
            mode = Mode.TV
            _state.value = TransportState.CONNECTING
            if (bridge.isRunning.value) bridge.stop()
            stopDiscovery()

            val advertised = target.port?.takeIf { it in 1..65535 }
                ?: AndroidTvRemoteClient.DEFAULT_COMMAND_PORT
            val ports = discovery.portsFor(advertised)
            _state.value = TransportState.CONNECTING
            _statusMessage.value = if (tvClient.isPaired(host)) {
                context.getString(R.string.wf_05, target.name)
            } else {
                context.getString(R.string.wf_06, target.name)
            }

            // Pairing port fallback: TVs that advertise a non-standard command
            // port get a derived pairing port that is sometimes refused. A
            // refused port fails fast; a port that reaches the on-screen-code
            // prompt stops the loop (a rejected code must not re-prompt).
            suspend fun runPairing(): Boolean {
                val pairPorts = listOf(
                    ports.first,
                    AndroidTvRemoteClient.DEFAULT_PAIR_PORT,
                    advertised,
                    AndroidTvRemoteClient.DEFAULT_COMMAND_PORT
                ).distinct().filter { it in 1..65535 }
                for (p in pairPorts) {
                    if (tvClient.pair(host, p)) return true
                    if (tvClient.reachedCodePrompt) return false
                }
                return false
            }

            if (!tvClient.isPaired(host) && !runPairing()) {
                _state.value = TransportState.ERROR
                _statusMessage.value = tvClient.status.value
                return
            }

            // Command session: advertised/derived port first, then the
            // standard one. Never fall back to the pairing port — the TV
            // accepts TLS there but never starts the remote handshake.
            val cmdPorts = listOf(
                ports.second,
                advertised,
                AndroidTvRemoteClient.DEFAULT_COMMAND_PORT
            ).distinct().filter { it in 1..65535 && it != AndroidTvRemoteClient.DEFAULT_PAIR_PORT }
            var ok = false
            for (p in cmdPorts) {
                ok = tvClient.connectRemote(host, p)
                if (ok) break
                // Pinned certificate no longer matches the TV (factory reset,
                // TV update, another TV behind the same IP): forget the pin
                // and re-pair once instead of failing on every attempt.
                if (tvClient.consumeCertificateFailure() && tvClient.isPaired(host)) {
                    tvClient.forget(host)
                    _statusMessage.value = context.getString(R.string.wf_06, target.name)
                    if (runPairing()) {
                        ok = tvClient.connectRemote(host, p)
                    }
                    break
                }
            }
            _state.value = if (ok) TransportState.CONNECTED else TransportState.ERROR
            if (ok && tvClient.state.value != AndroidTvRemoteClient.SessionState.READY) {
                // The reader died inside the handshake window — never claim
                // CONNECTED for a socket that is already gone.
                _state.value = TransportState.DISCONNECTED
            }
            _statusMessage.value = tvClient.status.value
        } else {
            // Laptop → local browser bridge (zero-install)
            mode = Mode.BRIDGE
            _state.value = TransportState.CONNECTING
            tvClient.close()
            stopDiscovery()
            try {
                bridge.start()
                _state.value = TransportState.CONNECTED
                _statusMessage.value = context.getString(R.string.wf_07, bridge.url)
            } catch (e: Exception) {
                Log.e(TAG, "bridge start failed", e)
                _state.value = TransportState.ERROR
                _statusMessage.value = context.getString(R.string.wf_08, e.message)
            }
        }
    }

    /** Called by the pairing dialog when the user types the 6-hex code. */
    fun submitPairingCode(code: String) = tvClient.submitPairingCode(code)

    fun cancelPairing() = tvClient.cancelPairing()

    override fun disconnect() {
        val wasBridge = mode == Mode.BRIDGE
        tvClient.close()
        bridge.stop()
        stopDiscovery()
        _currentTarget.value = null
        _statusMessage.value = context.getString(if (wasBridge) R.string.wf_10 else R.string.wf_09)
        _state.value = TransportState.DISCONNECTED
    }

    override fun release() {
        disconnect()
        stopDiscovery()
        tvClient.release()
        bridge.release()
        scope.cancel()
    }

    // ------------------------------------------------------------------
    // Reports
    // ------------------------------------------------------------------

    override suspend fun sendKeyboardReport(modifiers: Int, keyCodes: IntArray) {
        if (mode != Mode.TV) return // bridge mode consumes text, not raw reports
        for (usage in keyCodes) {
            if (usage == 0) continue
            val keycode = usageToKeycode(usage) ?: continue
            // Modifier-aware taps: Alt+Shift / Win+Space style switches are
            // handled by sendLayoutSwitch() which uses Android's own shortcuts.
            tvClient.sendKey(keycode)
        }
    }

    override suspend fun sendMouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int) {
        if (mode != Mode.TV) return
        // TVs have no pointer — approximate with D-pad navigation.
        if (buttons and HidDescriptor.MOUSE_LEFT != 0) {
            tvClient.sendKey(AndroidTvRemoteClient.Key.DPAD_CENTER)
            return
        }
        if (buttons and HidDescriptor.MOUSE_RIGHT != 0) {
            tvClient.sendKey(AndroidTvRemoteClient.Key.BACK)
            return
        }
        val step = if (wheel != 0) wheel else if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) dx else dy
        if (step == 0) return
        val keycode = when {
            wheel != 0 -> if (wheel > 0) AndroidTvRemoteClient.Key.DPAD_DOWN else AndroidTvRemoteClient.Key.DPAD_UP
            kotlin.math.abs(dx) >= kotlin.math.abs(dy) ->
                if (dx > 0) AndroidTvRemoteClient.Key.DPAD_RIGHT else AndroidTvRemoteClient.Key.DPAD_LEFT
            else -> if (dy > 0) AndroidTvRemoteClient.Key.DPAD_DOWN else AndroidTvRemoteClient.Key.DPAD_UP
        }
        tvClient.sendKey(keycode)
    }

    override suspend fun sendConsumerReport(bitMask: Int) {
        if (mode != Mode.TV) return
        val keycodes = consumerKeycodes(bitMask)
        for (kc in keycodes) tvClient.sendKey(kc)
    }

    override fun sendText(text: String) {
        when (mode) {
            Mode.TV -> tvClient.sendText(text)
            Mode.BRIDGE -> bridge.broadcast(text)
        }
    }

    override fun sendKeyStroke(usage: Int, shift: Boolean) {
        if (mode != Mode.TV) return
        val keycode = usageToKeycode(usage) ?: return
        tvClient.sendKey(keycode)
    }

    /** Sends the OS layout-switch shortcut to the TARGET device. */
    fun sendLayoutSwitch(winSpace: Boolean) {
        if (mode != Mode.TV) return
        // Android TV / Google TV switch input languages with the same
        // Win+Space / Alt+Shift conventions as desktops when a keyboard is
        // attached; also try KEYCODE_SWITCH_CHARSET as a universal fallback.
        if (winSpace) {
            tvClient.sendKey(AndroidTvRemoteClient.Key.SEARCH) // fallback no-op safe
        } else {
            tvClient.sendKey(95) // KEYCODE_SWITCH_CHARSET
        }
    }

    // ------------------------------------------------------------------
    // Code maps
    // ------------------------------------------------------------------

    private fun usageToKeycode(usage: Int): Int? = when (usage) {
        0x28 -> AndroidTvRemoteClient.Key.ENTER
        0x29 -> AndroidTvRemoteClient.Key.BACK
        0x2A -> AndroidTvRemoteClient.Key.DEL
        0x2B -> 61   // KEYCODE_TAB
        0x2C -> 62   // KEYCODE_SPACE
        0x4A -> AndroidTvRemoteClient.Key.HOME
        0x4B -> 92   // KEYCODE_PAGE_UP
        0x4C -> 112  // KEYCODE_FORWARD_DEL
        0x4D -> 123  // KEYCODE_MOVE_END
        0x4E -> 93   // KEYCODE_PAGE_DOWN
        0x4F -> AndroidTvRemoteClient.Key.DPAD_RIGHT
        0x50 -> AndroidTvRemoteClient.Key.DPAD_LEFT
        0x51 -> AndroidTvRemoteClient.Key.DPAD_DOWN
        0x52 -> AndroidTvRemoteClient.Key.DPAD_UP
        0x65 -> AndroidTvRemoteClient.Key.MENU
        in 0x04..0x1D -> 29 + (usage - 0x04)   // A..Z → KEYCODE_A..Z
        in 0x1E..0x27 -> 7 + (usage - 0x1E)    // 1..9,0 → KEYCODE_0..9
        else -> null
    }

    private fun consumerKeycodes(bitMask: Int): List<Int> = buildList {
        fun bit(pos: Int) = (bitMask shr pos) and 1 == 1
        if (bit(HidDescriptor.Consumer.VOLUME_UP)) add(AndroidTvRemoteClient.Key.VOLUME_UP)
        if (bit(HidDescriptor.Consumer.VOLUME_DOWN)) add(AndroidTvRemoteClient.Key.VOLUME_DOWN)
        if (bit(HidDescriptor.Consumer.MUTE)) add(AndroidTvRemoteClient.Key.MUTE)
        if (bit(HidDescriptor.Consumer.PLAY_PAUSE)) add(AndroidTvRemoteClient.Key.MEDIA_PLAY_PAUSE)
        if (bit(HidDescriptor.Consumer.NEXT_TRACK)) add(AndroidTvRemoteClient.Key.MEDIA_NEXT)
        if (bit(HidDescriptor.Consumer.PREV_TRACK)) add(AndroidTvRemoteClient.Key.MEDIA_PREVIOUS)
        if (bit(HidDescriptor.Consumer.STOP)) add(AndroidTvRemoteClient.Key.MEDIA_STOP)
        if (bit(HidDescriptor.Consumer.PLAY)) add(AndroidTvRemoteClient.Key.MEDIA_PLAY)
        if (bit(HidDescriptor.Consumer.PAUSE)) add(AndroidTvRemoteClient.Key.MEDIA_PAUSE)
        if (bit(HidDescriptor.Consumer.RECORD)) add(AndroidTvRemoteClient.Key.MEDIA_RECORD)
        if (bit(HidDescriptor.Consumer.FAST_FORWARD)) add(AndroidTvRemoteClient.Key.MEDIA_FAST_FORWARD)
        if (bit(HidDescriptor.Consumer.REWIND)) add(AndroidTvRemoteClient.Key.MEDIA_REWIND)
        if (bit(HidDescriptor.Consumer.AC_HOME)) add(AndroidTvRemoteClient.Key.HOME)
        if (bit(HidDescriptor.Consumer.AC_BACK)) add(AndroidTvRemoteClient.Key.BACK)
        if (bit(HidDescriptor.Consumer.AC_EXIT)) add(AndroidTvRemoteClient.Key.HOME)
        if (bit(HidDescriptor.Consumer.CHANNEL_UP)) add(AndroidTvRemoteClient.Key.CHANNEL_UP)
        if (bit(HidDescriptor.Consumer.CHANNEL_DOWN)) add(AndroidTvRemoteClient.Key.CHANNEL_DOWN)
        if (bit(HidDescriptor.Consumer.BRIGHTNESS_UP)) add(AndroidTvRemoteClient.Key.BRIGHTNESS_UP)
        if (bit(HidDescriptor.Consumer.BRIGHTNESS_DOWN)) add(AndroidTvRemoteClient.Key.BRIGHTNESS_DOWN)
    }

    /**
     * Sends a raw Android keycode (TV_INPUT, POWER, GUIDE, INFO, SETTINGS…).
     * Used by the advanced remote keys — Wi-Fi mode only; Bluetooth mode
     * falls back to the closest HID equivalents in the ViewModel.
     */
    fun sendKeyCode(keyCode: Int) {
        if (mode != Mode.TV) return
        tvClient.sendKey(keyCode)
    }
}
