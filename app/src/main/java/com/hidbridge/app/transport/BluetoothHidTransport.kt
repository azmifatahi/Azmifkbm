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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val profileMutex = Mutex()
    private val registrationMutex = Mutex()
    private val connectMutex = Mutex()
    private var registrationRequested = false
    private var registrationResult: CompletableDeferred<Boolean>? = null
    private var profileGeneration = 0
    @Volatile private var acceptingIncoming = false
    private var pendingBondAddress: String? = null

    // ---------------------------------------------------------------------
    // Profile proxy + registration
    // ---------------------------------------------------------------------

    /** Acquires the HID-device profile proxy once, even if UI and restore race. */
    suspend fun ensureProfile(): Boolean = profileMutex.withLock {
        val ad = adapter ?: run {
            _statusMessage.value = context.getString(R.string.bt_02)
            return@withLock false
        }
        val enabled = try { ad.isEnabled } catch (_: SecurityException) {
            _statusMessage.value = context.getString(R.string.bt_10)
            return@withLock false
        }
        if (!enabled) {
            _statusMessage.value = context.getString(R.string.bt_03)
            return@withLock false
        }
        if (hidDevice != null) return@withLock true

        val generation = ++profileGeneration
        val bound = withTimeoutOrNull(8_000) {
            suspendCancellableCoroutine { cont ->
                val listener = object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                        if (generation != profileGeneration) return
                        if (profile == BluetoothProfile.HID_DEVICE && proxy is BluetoothHidDevice) {
                            hidDevice = proxy
                            if (cont.isActive) cont.resume(true)
                        } else if (cont.isActive) cont.resume(false)
                    }

                    override fun onServiceDisconnected(profile: Int) {
                        if (generation != profileGeneration || profile != BluetoothProfile.HID_DEVICE) return
                        hidDevice = null
                        hostDevice = null
                        registrationRequested = false
                        registrationResult?.complete(false)
                        _isRegistered.value = false
                        _state.value = TransportState.DISCONNECTED
                        _statusMessage.value = context.getString(R.string.bt_08)
                    }
                }
                try {
                    val ok = ad.getProfileProxy(context, listener, BluetoothProfile.HID_DEVICE)
                    if (!ok && cont.isActive) cont.resume(false)
                } catch (e: SecurityException) {
                    _statusMessage.value = context.getString(R.string.bt_10)
                    if (cont.isActive) cont.resume(false)
                }
            }
        }
        if (bound == null) _statusMessage.value = context.getString(R.string.bt_04)
        bound == true
    }

    /** Registers the composite SDP record so hosts see a keyboard, mouse and remote. */
    suspend fun registerApp(): Boolean = registrationMutex.withLock {
        val hid = hidDevice ?: if (ensureProfile()) hidDevice else null
        if (hid == null) return@withLock false
        if (_isRegistered.value) return@withLock true
        if (registrationRequested) {
            val existing = registrationResult
            return@withLock if (existing == null) true else withTimeoutOrNull(3_000) { existing.await() } ?: true
        }

        val sdp = BluetoothHidDeviceAppSdpSettings(
            SDP_NAME, SDP_DESCRIPTION, SDP_PROVIDER,
            BluetoothHidDevice.SUBCLASS1_COMBO, HidDescriptor.DESCRIPTOR
        )
        val registration = CompletableDeferred<Boolean>()
        registrationResult = registration
        registrationRequested = true
        val callback = object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                if (registrationResult !== registration) return
                _isRegistered.value = registered
                if (!registered) registrationRequested = false
                registration.complete(registered)
                if (registered && pluggedDevice != null) adoptHost(pluggedDevice)
                Log.d(TAG, "HID app registered=$registered device=$pluggedDevice")
            }

            override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                Log.d(TAG, "connection state=$state device=$device")
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> if (device != null) adoptHost(device)
                    BluetoothProfile.STATE_CONNECTING -> {
                        if (!acceptingIncoming || !matchesHost(device)) return
                        _state.value = TransportState.CONNECTING
                        _statusMessage.value = context.getString(R.string.bt_07)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (!acceptingIncoming || !matchesHost(device)) return
                        hostDevice = null
                        _state.value = TransportState.DISCONNECTED
                        _statusMessage.value = context.getString(R.string.bt_08)
                    }
                }
            }

            override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
                val current = hidDevice ?: return
                val payload = when (id.toInt() and 0xFF) {
                    HidDescriptor.REPORT_ID_KEYBOARD -> ByteArray(HidDescriptor.KEYBOARD_REPORT_SIZE)
                    HidDescriptor.REPORT_ID_MOUSE -> ByteArray(HidDescriptor.MOUSE_REPORT_SIZE)
                    else -> ByteArray(HidDescriptor.CONSUMER_REPORT_SIZE)
                }
                try { current.replyReport(device ?: return, type, id, payload) }
                catch (e: SecurityException) { Log.w(TAG, "replyReport denied", e) }
            }

            override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) { }
            override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) { }
            override fun onInterruptData(device: BluetoothDevice?, reportId: Byte, data: ByteArray?) { }

            override fun onVirtualCableUnplug(device: BluetoothDevice?) {
                if (!acceptingIncoming || !matchesHost(device)) return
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
        if (!result) {
            registrationRequested = false
            registrationResult = null
            _isRegistered.value = false
            _statusMessage.value = context.getString(R.string.bt_12)
            return@withLock false
        }
        _statusMessage.value = context.getString(R.string.bt_11)
        // The request was accepted. Some OEMs never send the registration
        // callback; keep the old optimistic fallback after a bounded wait.
        val confirmed = withTimeoutOrNull(3_000) { registration.await() }
        if (confirmed == false) {
            registrationRequested = false
            _isRegistered.value = false
            _statusMessage.value = context.getString(R.string.bt_12)
            return@withLock false
        }
        _isRegistered.value = true
        true
    }

    @SuppressLint("MissingPermission")
    private fun adoptHost(device: BluetoothDevice) {
        if (!acceptingIncoming) {
            try { hidDevice?.disconnect(device) } catch (_: SecurityException) { }
            return
        }
        val target = toTarget(device)
        hostDevice = device
        _currentTarget.value = target
        _state.value = TransportState.CONNECTED
        _statusMessage.value = context.getString(R.string.bt_06, target.name)
    }

    private fun matchesHost(device: BluetoothDevice?): Boolean {
        if (device == null) return true
        val address = hostDevice?.let { safeAddress(it) } ?: _currentTarget.value?.address
        return address == null || address == safeAddress(device)
    }

    // ---------------------------------------------------------------------
    // Discovery
    // ---------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    override suspend fun discover() {
        acceptingIncoming = true
        val ad = adapter ?: return
        val enabled = try { ad.isEnabled } catch (_: SecurityException) {
            _statusMessage.value = context.getString(R.string.bt_10)
            return
        }
        if (!enabled) {
            _statusMessage.value = context.getString(R.string.bt_13)
            return
        }
        ensureProfile()
        registerApp()
        registerReceiver()
        refreshBonded()

        if (_state.value != TransportState.CONNECTED) {
            _state.value = TransportState.SCANNING
            _statusMessage.value = context.getString(R.string.bt_14)
        }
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
    fun stopDiscovery() {
        try { if (adapter?.isDiscovering == true) adapter?.cancelDiscovery() } catch (_: Exception) { }
        if (_state.value == TransportState.SCANNING) {
            _state.value = TransportState.DISCONNECTED
            _statusMessage.value = context.getString(R.string.status_disconnected)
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
                        _state.value = if (hostDevice != null) TransportState.CONNECTED else TransportState.DISCONNECTED
                        _statusMessage.value = if (hostDevice != null) context.getString(R.string.bt_06, _currentTarget.value?.name ?: context.getString(R.string.bt_device))
                            else if (_discoveredDevices.value.isEmpty()) context.getString(R.string.bt_16)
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
                    if (bondState == BluetoothDevice.BOND_BONDED && device?.let { safeAddress(it) } == pendingBondAddress) {
                        pendingBondAddress = null
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                        BluetoothAdapter.STATE_OFF -> {
                            hostDevice = null
                            hidDevice = null
                            profileGeneration++
                            registrationRequested = false
                            registrationResult?.complete(false)
                            registrationResult = null
                            _isRegistered.value = false
                            _state.value = TransportState.DISCONNECTED
                            _statusMessage.value = context.getString(R.string.bt_13)
                        }
                        BluetoothAdapter.STATE_ON -> refreshBonded()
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
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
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
        val address = safeAddress(device)
        val name = try {
            device.name ?: context.getString(R.string.bt_18)
        } catch (e: SecurityException) {
            context.getString(R.string.bt_19)
        }
        return TransportTarget(
            id = address ?: "unknown",
            name = name,
            kind = guessKind(name),
            address = address
        )
    }

    @SuppressLint("MissingPermission")
    private fun safeAddress(device: BluetoothDevice): String? = try { device.address } catch (_: SecurityException) { null }

    private fun guessKind(name: String?): DeviceKind {
        val n = name?.lowercase() ?: return DeviceKind.UNKNOWN
        val tvHints = listOf("tv", "android tv", "google tv", "chromecast", "samsung", "lg ", "sony", "tcl", "hisense", "mi box", "fire tv")
        return if (tvHints.any { n.contains(it) }) DeviceKind.TV else DeviceKind.LAPTOP
    }

    // ---------------------------------------------------------------------
    // Connect / disconnect
    // ---------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    override suspend fun connect(target: TransportTarget) = connectMutex.withLock {
        connectInternal(target)
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectInternal(target: TransportTarget) {
        val ad = adapter ?: run {
            _state.value = TransportState.ERROR
            _statusMessage.value = context.getString(R.string.bt_02)
            return
        }
        val address = target.address ?: run {
            _state.value = TransportState.ERROR
            _statusMessage.value = context.getString(R.string.bt_21)
            return
        }
        acceptingIncoming = true
        if (_state.value == TransportState.CONNECTED && _currentTarget.value?.address == address) return
        if (_state.value == TransportState.CONNECTED) disconnect()
        acceptingIncoming = true
        if (!ensureProfile() || !registerApp()) {
            _state.value = TransportState.ERROR
            return
        }
        registerReceiver()
        refreshBonded()
        val hid = hidDevice ?: run {
            _statusMessage.value = context.getString(R.string.bt_20)
            _state.value = TransportState.ERROR
            return
        }
        _state.value = TransportState.CONNECTING
        _statusMessage.value = context.getString(R.string.bt_22, target.name)
        _currentTarget.value = target

        try { if (ad.isDiscovering) ad.cancelDiscovery() } catch (_: SecurityException) { }
        val device = try { ad.getRemoteDevice(address) } catch (e: IllegalArgumentException) {
            _state.value = TransportState.ERROR
            _statusMessage.value = context.getString(R.string.bt_23)
            return
        } catch (e: SecurityException) {
            _state.value = TransportState.ERROR
            _statusMessage.value = context.getString(R.string.bt_10)
            return
        }

        try {
            if (device.bondState != BluetoothDevice.BOND_BONDED) {
                pendingBondAddress = address
                if (!device.createBond() && device.bondState == BluetoothDevice.BOND_NONE) {
                    _state.value = TransportState.ERROR
                    _statusMessage.value = context.getString(R.string.bt_25)
                    return
                }
                val bonded = withTimeoutOrNull(15_000) {
                    while (device.bondState != BluetoothDevice.BOND_BONDED) kotlinx.coroutines.delay(250)
                    true
                }
                if (bonded != true) {
                    _state.value = TransportState.DISCONNECTED
                    _statusMessage.value = context.getString(R.string.bt_24)
                    return
                }
            }
            pendingBondAddress = null
            if (hid.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED) {
                adoptHost(device)
                return
            }
            if (!hid.connect(device)) {
                _state.value = TransportState.ERROR
                _statusMessage.value = context.getString(R.string.bt_25)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.e(TAG, "connect denied", e)
            _state.value = TransportState.ERROR
            _statusMessage.value = context.getString(R.string.bt_10)
        } catch (e: Exception) {
            Log.w(TAG, "connect failed", e)
            _state.value = TransportState.ERROR
            _statusMessage.value = context.getString(R.string.bt_25)
        }
    }

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        acceptingIncoming = false
        pendingBondAddress = null
        stopDiscovery()
        val devices = (listOfNotNull(hostDevice) + try {
            hidDevice?.connectedDevices ?: emptyList()
        } catch (_: Exception) { emptyList() }).distinctBy { safeAddress(it) }
        for (device in devices) {
            try { hidDevice?.disconnect(device) } catch (_: SecurityException) { }
        }
        hostDevice = null
        _currentTarget.value = null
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
        scope.cancel()
    }
}
