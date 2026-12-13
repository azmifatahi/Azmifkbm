package com.hidbridge.app.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import com.hidbridge.app.hid.HidDescriptor
import com.hidbridge.app.hid.HidKeymapTranslator
import com.hidbridge.app.hid.KeystrokeQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import com.hidbridge.app.R

/**
 * Bluetooth HID (peripheral) transport — the **zero-install** primary mode.
 *
 * The phone registers itself as a standard composite HID device
 * (keyboard + mouse + consumer control). The target laptop / TV pairs with it
 * exactly like a physical Bluetooth keyboard: nothing is installed on the
 * host. All reports flow through [BluetoothHidDevice.sendReport] and long
 * texts are serialized by a [KeystrokeQueue] (10 ms between reports).
 *
 * Android 12+ runtime permissions (BLUETOOTH_CONNECT / SCAN / ADVERTISE) and
 * legacy permissions are handled by the UI layer before calling in here;
 * this class assumes they are granted.
 */
class BluetoothHidTransport(
    private val context: Context,
    private val interKeyDelayMs: Long = 10L
) : InputTransportManager {

    companion object {
        private const val TAG = "BluetoothHidTransport"
        private const val SDP_NAME = "HidBridge"
        private const val SDP_DESCRIPTION = "Android HID Keyboard, Mouse & Remote"
        private const val SDP_PROVIDER = "HidBridge"
        private const val DISCOVERABLE_SECONDS = 300
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(TransportState.DISCONNECTED)
    private val _currentTarget = MutableStateFlow<TransportTarget?>(null)
    private val _statusMessage = MutableStateFlow(context.getString(R.string.status_disconnected))
    private val _discoveredDevices = MutableStateFlow<List<TransportTarget>>(emptyList())
    private val _bondedDevices = MutableStateFlow<List<TransportTarget>>(emptyList())
    private val _isRegistered = MutableStateFlow(false)

    override val state: StateFlow<TransportState> = _state
    override val currentTarget: StateFlow<TransportTarget?> = _currentTarget
    override val statusMessage: StateFlow<String> = _statusMessage

    val discoveredDevices: StateFlow<List<TransportTarget>> = _discoveredDevices
    val bondedDevices: StateFlow<List<TransportTarget>> = _bondedDevices
    val isRegistered: StateFlow<Boolean> = _isRegistered

    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = manager?.adapter

    private var hidDevice: BluetoothHidDevice? = null
    /** The HID host we are currently connected to (required by sendReport). */
    @Volatile
    private var hostDevice: BluetoothDevice? = null
    private val mainExecutor: Executor = context.mainExecutor
    private val queue = KeystrokeQueue(interKeyDelayMs)
    private var receiverRegistered = false

    // ---------------------------------------------------------------------
    // Profile proxy + registration
    // ---------------------------------------------------------------------

    /** Acquires the HID-device profile proxy. Call once from the UI. */
    suspend fun ensureProfile(): Boolean {
        val ad = adapter ?: run {
            _statusMessage.value = context.getString(R.string.bt_02)
            return false
        }
        if (!ad.isEnabled) {
            _statusMessage.value = context.getString(R.string.bt_03)
            return false
        }
        if (hidDevice != null) return true

        // getProfileProxy can silently hang on some ROMs (this used to freeze
        // discovery behind an unbounded suspend). Give it8 seconds, then fail.
        val bound = withTimeoutOrNull(8_000) {
            suspendCancellableCoroutine { cont ->
                val listener = object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                        if (profile == BluetoothProfile.HID_DEVICE && proxy is BluetoothHidDevice) {
                            hidDevice = proxy
                            if (cont.isActive) cont.resume(true)
                        } else if (cont.isActive) {
                            cont.resume(false)
                        }
                    }

                    override fun onServiceDisconnected(profile: Int) {
                        if (profile == BluetoothProfile.HID_DEVICE) {
                            hidDevice = null
                            _isRegistered.value = false
                        }
                    }
                }
                val ok = ad.getProfileProxy(context, listener, BluetoothProfile.HID_DEVICE)
                if (!ok && cont.isActive) cont.resume(false)
            }
        }
        if (bound == null) {
            _statusMessage.value = context.getString(R.string.bt_04)
            return false
        }
        return bound
    }

    /**
     * Registers the composite SDP record so hosts see us as a keyboard+mouse
     * (and remote). Idempotent.
     */
    suspend fun registerApp(): Boolean {
        val hid = hidDevice ?: ensureProfile().let { hidDevice } ?: return false
        if (_isRegistered.value) return true

        // Android 10+ (API 29) signature: 5 params — no country code.
        val sdp = BluetoothHidDeviceAppSdpSettings(
            SDP_NAME,
            SDP_DESCRIPTION,
            SDP_PROVIDER,
            BluetoothHidDevice.SUBCLASS1_COMBO, // keyboard + mouse
            HidDescriptor.DESCRIPTOR
        )

        // Nested callback class: BluetoothHidDevice.Callback (API 29+).
        // Every method has a default empty body — we override all of them.
        val callback = object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                _isRegistered.value = registered
                Log.d(TAG, "HID app registered=$registered device=$pluggedDevice")
            }

            override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                Log.d(TAG, "connection state=$state device=$device")
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        hostDevice = device
                        _state.value = TransportState.CONNECTED
                        _currentTarget.value = TransportTarget(
                            id = device?.address ?: "host",
                            name = device?.name ?: context.getString(R.string.bt_05),
                            kind = guessKind(device?.name),
                            address = device?.address
                        )
                        _statusMessage.value = context.getString(
                            R.string.bt_06,
                            device?.name ?: context.getString(R.string.bt_device)
                        )
                    }
                    BluetoothProfile.STATE_CONNECTING -> {
                        _state.value = TransportState.CONNECTING
                        _statusMessage.value = context.getString(R.string.bt_07)
                    }
                    else -> {
                        hostDevice = null
                        if (_state.value == TransportState.CONNECTED) {
                            _state.value = TransportState.DISCONNECTED
                            _statusMessage.value = context.getString(R.string.bt_08)
                        }
                    }
                }
            }

            override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
                // Reply with an empty report so hosts that probe us don't hang.
                val hid = hidDevice ?: return
                val payload = when (id.toInt() and 0xFF) {
                    HidDescriptor.REPORT_ID_KEYBOARD -> ByteArray(HidDescriptor.KEYBOARD_REPORT_SIZE)
                    HidDescriptor.REPORT_ID_MOUSE -> ByteArray(HidDescriptor.MOUSE_REPORT_SIZE)
                    else -> ByteArray(HidDescriptor.CONSUMER_REPORT_SIZE)
                }
                try {
                    hid.replyReport(device ?: return, type, id, payload)
                } catch (e: SecurityException) {
                    Log.w(TAG, "replyReport denied", e)
                }
            }

            override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
                // LED reports (caps-lock etc.) — nothing to act on.
            }

            override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
                // Boot/report protocol negotiation — nothing to act on.
            }

            override fun onInterruptData(device: BluetoothDevice?, reportId: Byte, data: ByteArray?) {
                // Output reports from the host (e.g. LED state) — ignored.
            }

            override fun onVirtualCableUnplug(device: BluetoothDevice?) {
                Log.d(TAG, "virtual cable unplug from ${device?.name}")
                hostDevice = null
                _state.value = TransportState.DISCONNECTED
                _statusMessage.value = context.getString(R.string.bt_09)
            }
        }

        val result = try {
            hid.registerApp(sdp, null, null, mainExecutor, callback)
        } catch (e: SecurityException) {
            Log.e(TAG, "registerApp denied — missing BLUETOOTH_CONNECT?", e)
            _statusMessage.value = context.getString(R.string.bt_10)
            false
        }
        if (result) {
            _isRegistered.value = true
            _statusMessage.value = context.getString(R.string.bt_11)
        } else {
            _statusMessage.value = context.getString(R.string.bt_12)
        }
        return result
    }

    // ---------------------------------------------------------------------
    // Discovery
    // ---------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    override suspend fun discover() {
        val ad = adapter ?: return
        if (!ad.isEnabled) {
            _statusMessage.value = context.getString(R.string.bt_13)
            return
        }
        ensureProfile()
        registerApp()
        registerReceiver()
        refreshBonded()

        _state.value = TransportState.SCANNING
        _statusMessage.value = context.getString(R.string.bt_14)
        _discoveredDevices.value = emptyList()

        // Re-trigger discovery if one is already running.
        try {
            if (ad.isDiscovering) ad.cancelDiscovery()
            ad.startDiscovery()
        } catch (e: SecurityException) {
            _state.value = TransportState.DISCONNECTED
            _statusMessage.value = context.getString(R.string.bt_15)
            Log.w(TAG, "startDiscovery failed", e)
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshBonded() {
        val ad = adapter ?: return
        val bonded = try {
            ad.bondedDevices ?: emptySet()
        } catch (e: SecurityException) {
            emptySet()
        }
        _bondedDevices.value = bonded.mapNotNull { toTarget(it) }
    }

    private val foundReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    val target = device?.let { toTarget(it) } ?: return
                    val list = _discoveredDevices.value
                    if (list.none { it.id == target.id }) {
                        _discoveredDevices.value = list + target
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    if (_state.value == TransportState.SCANNING) {
                        _state.value = if (hidDevice?.getConnectedDevices()?.isNotEmpty() == true)
                            TransportState.CONNECTED else TransportState.DISCONNECTED
                        _statusMessage.value =
                            if (_discoveredDevices.value.isEmpty()) context.getString(R.string.bt_16)
                            else context.getString(R.string.bt_17, _discoveredDevices.value.size)
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    refreshBonded()
                    val device: BluetoothDevice? =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                    if (bondState == BluetoothDevice.BOND_BONDED && device != null) {
                        scope.launch { connect(toTarget(device)) }
                    }
                }
            }
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(foundReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(foundReceiver, filter)
        }
        receiverRegistered = true
    }

    @SuppressLint("MissingPermission")
    private fun toTarget(device: BluetoothDevice): TransportTarget {
        val name = try {
            device.name ?: context.getString(R.string.bt_18)
        } catch (e: SecurityException) {
            context.getString(R.string.bt_19)
        }
        return TransportTarget(
            id = device.address,
            name = name,
            kind = guessKind(name),
            address = device.address
        )
    }

    private fun guessKind(name: String?): DeviceKind {
        val n = name?.lowercase() ?: return DeviceKind.UNKNOWN
        val tvHints = listOf("tv", "android tv", "google tv", "chromecast", "samsung", "lg ", "sony", "tcl", "hisense", "mi box", "fire tv")
        return if (tvHints.any { n.contains(it) }) DeviceKind.TV else DeviceKind.LAPTOP
    }

    // ---------------------------------------------------------------------
    // Connect / disconnect
    // ---------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    override suspend fun connect(target: TransportTarget) {
        val ad = adapter ?: return
        ensureProfile()
        registerApp()
        registerReceiver()

        val hid = hidDevice ?: run {
            _statusMessage.value = context.getString(R.string.bt_20)
            _state.value = TransportState.ERROR
            return
        }
        val address = target.address ?: run {
            _statusMessage.value = context.getString(R.string.bt_21)
            return
        }

        _state.value = TransportState.CONNECTING
        _statusMessage.value = context.getString(R.string.bt_22, target.name)
        _currentTarget.value = target

        try {
            if (ad.isDiscovering) ad.cancelDiscovery()
        } catch (_: SecurityException) {
        }

        val device = try {
            ad.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            _state.value = TransportState.ERROR
            _statusMessage.value = context.getString(R.string.bt_23)
            return
        }

        // Start bonding if needed, then push the HID connection.
        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            try {
                device.createBond()
            } catch (e: SecurityException) {
                Log.w(TAG, "createBond denied", e)
            }
            // Wait up to 15 s for the bond to complete.
            val bonded = withTimeoutOrNull(15_000) {
                while (device.bondState != BluetoothDevice.BOND_BONDED) {
                    kotlinx.coroutines.delay(250)
                }
                true
            }
            if (bonded != true) {
                _state.value = TransportState.DISCONNECTED
                _statusMessage.value = context.getString(R.string.bt_24)
                return
            }
        }

        val ok = try {
            hid.connect(device)
        } catch (e: SecurityException) {
            Log.e(TAG, "connect denied", e)
            false
        }
        if (!ok) {
            _statusMessage.value = context.getString(R.string.bt_25)
        }
    }

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        try {
            val devices = hidDevice?.connectedDevices ?: emptyList()
            devices.forEach { d -> try { hidDevice?.disconnect(d) } catch (_: SecurityException) {} }
        } catch (e: Exception) {
            Log.w(TAG, "disconnect failed", e)
        }
        _state.value = TransportState.DISCONNECTED
        _statusMessage.value = context.getString(R.string.bt_26)
    }

    /** Makes the phone visible to hosts for [DISCOVERABLE_SECONDS] seconds. */
    fun createDiscoverableIntent(): Intent =
        Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, DISCOVERABLE_SECONDS)
        }

    /** True when another HID application already occupies the profile. */
    fun isBusy(): Boolean = adapter?.getProfileConnectionState(BluetoothProfile.HID_DEVICE) ==
        BluetoothProfile.STATE_CONNECTED && !_isRegistered.value

    // ---------------------------------------------------------------------
    // Reports
    // ---------------------------------------------------------------------

    private suspend fun sendRaw(reportId: Int, payload: ByteArray) {
        val hid = hidDevice ?: return
        if (!_isRegistered.value) return
        // sendReport() needs the target host device (API 29+ signature).
        val target = hostDevice
            ?: try {
                hid.connectedDevices?.firstOrNull()
            } catch (e: SecurityException) {
                null
            }
            ?: return
        try {
            hid.sendReport(target, reportId, payload)
        } catch (e: SecurityException) {
            Log.w(TAG, "sendReport denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "sendReport failed", e)
        }
    }

    override suspend fun sendKeyboardReport(modifiers: Int, keyCodes: IntArray) {
        sendRaw(HidDescriptor.REPORT_ID_KEYBOARD, HidDescriptor.keyboardReport(modifiers, keyCodes))
    }

    override suspend fun sendMouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int) {
        sendRaw(HidDescriptor.REPORT_ID_MOUSE, HidDescriptor.mouseReport(buttons, dx, dy, wheel))
    }

    override suspend fun sendConsumerReport(bitMask: Int) {
        sendRaw(HidDescriptor.REPORT_ID_CONSUMER, HidDescriptor.consumerReport(bitMask))
    }

    override fun sendText(text: String) {
        val layout = _targetLayout
        val translation = HidKeymapTranslator.translate(text, layout)
        if (translation.unmapped.isNotEmpty()) {
            Log.w(TAG, "unmapped chars dropped: ${translation.unmapped.joinToString()}")
        }
        for (stroke in translation.strokes) {
            val modifiers = if (stroke.shift) HidDescriptor.MOD_LEFT_SHIFT else HidDescriptor.MOD_NONE
            queue.enqueuePressRelease(
                down = { sendKeyboardReport(modifiers, intArrayOf(stroke.usage)) },
                up = { sendKeyboardReport(HidDescriptor.MOD_NONE, intArrayOf(0)) }
            )
        }
    }

    override fun sendKeyStroke(usage: Int, shift: Boolean) {
        val modifiers = if (shift) HidDescriptor.MOD_LEFT_SHIFT else HidDescriptor.MOD_NONE
        queue.enqueuePressRelease(
            down = { sendKeyboardReport(modifiers, intArrayOf(usage)) },
            up = { sendKeyboardReport(HidDescriptor.MOD_NONE, intArrayOf(0)) }
        )
    }

    /** Sends a modifier-only report (e.g. Alt+Shift layout switch). */
    fun sendModifiers(modifiers: Int, holdMs: Long = 120L) {
        // press modifiers → hold → release, in strict queue order
        queue.enqueue { sendKeyboardReport(modifiers, intArrayOf(0)) }
        queue.enqueue(holdMs) { /* keep modifiers held */ }
        queue.enqueue { sendKeyboardReport(HidDescriptor.MOD_NONE, intArrayOf(0)) }
    }

    /** Sends a consumer-control tap (volume, media…). */
    fun sendConsumerTap(position: Int) {
        queue.enqueuePressRelease(
            down = { sendConsumerReport(1 shl position) },
            up = { sendConsumerReport(0) }
        )
    }

    /** Sends a mouse button tap (left/right/middle). */
    fun sendMouseTap(buttonBit: Int) {
        queue.enqueuePressRelease(
            down = { sendMouseReport(buttonBit, 0, 0, 0) },
            up = { sendMouseReport(0, 0, 0, 0) }
        )
    }

    // ------------------------------------------------------------------
    // Mouse fast path
    //
    // Pointer moves must never queue behind keystrokes: the queue spaces
    // every packet by10 ms and grows without bound while typing, which made
    // the cursor feel heavy. Moves are instead accumulated and flushed
    // together at ~120 Hz — one HID packet carries up to8 ms of motion and
    // nothing is lost between flushes.
    // ------------------------------------------------------------------
    private var pendingDx = 0
    private var pendingDy = 0
    private var pendingWheel = 0
    private var flushScheduled = false

    fun enqueueMouseMove(dx: Int, dy: Int, wheel: Int = 0) {
        synchronized(this) {
            pendingDx += dx
            pendingDy += dy
            pendingWheel += wheel
            if (flushScheduled) return
            flushScheduled = true
        }
        scope.launch {
            kotlinx.coroutines.delay(8)
            val (mx, my, mw) = synchronized(this@BluetoothHidTransport) {
                flushScheduled = false
                val triple = Triple(pendingDx, pendingDy, pendingWheel)
                pendingDx = 0
                pendingDy = 0
                pendingWheel = 0
                triple
            }
            if (mx == 0 && my == 0 && mw == 0) return@launch
            sendRaw(
                HidDescriptor.REPORT_ID_MOUSE,
                HidDescriptor.mouseReport(0, mx, my, mw)
            )
        }
    }

    @Volatile
    private var _targetLayout: HidKeymapTranslator.TargetLayout =
        HidKeymapTranslator.TargetLayout.ENGLISH

    var targetLayout: HidKeymapTranslator.TargetLayout
        get() = _targetLayout
        set(value) { _targetLayout = value }

    // ---------------------------------------------------------------------
    // Teardown
    // ---------------------------------------------------------------------

    override fun release() {
        disconnect()
        queue.close()
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(foundReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        val hid = hidDevice
        if (hid != null && _isRegistered.value) {
            try {
                hid.unregisterApp()
            } catch (e: SecurityException) {
                Log.w(TAG, "unregisterApp failed", e)
            }
        }
        _isRegistered.value = false
        try {
            adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice)
        } catch (_: Exception) {
        }
        hidDevice = null
        hostDevice = null
    }
}
