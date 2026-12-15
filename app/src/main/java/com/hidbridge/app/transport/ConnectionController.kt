package com.hidbridge.app.transport

import android.content.Context
import android.util.Log
import com.hidbridge.app.ConnectionService
import com.hidbridge.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Owns both transports for the lifetime of the application, not an Activity or
 * ViewModel. Bluetooth and Wi-Fi can stay connected independently; selecting a
 * mode only changes which one receives input. Explicit disconnects clear intent.
 */
class ConnectionController(private val context: Context) {

    companion object {
        private const val TAG = "ConnectionController"
        private const val PREFS = "hidbridge_session"
        private const val SCHEMA = "schema"
        private const val LEGACY_MODE = "mode"
        private const val LEGACY_TARGET = "target"
        private const val SELECTED_MODE = "selected_mode"
    }

    val bluetooth = BluetoothHidTransport(context)
    val wifi = WifiZeroInstallTransport(context)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Any()
    private val desired = mutableMapOf<ConnectionMode, TransportTarget>()
    private val attempts = mutableMapOf<ConnectionMode, Int>()
    private val nextRetryAt = mutableMapOf<ConnectionMode, Long>()
    private val attemptStartedAt = mutableMapOf<ConnectionMode, Long?>()
    private val jobs = mutableMapOf<ConnectionMode, Job>()
    private var restored = false
    private var serviceUntil = 0L
    private val clockOrigin = System.nanoTime()

    private val _mode = MutableStateFlow(
        when (prefs.getString(SELECTED_MODE, null) ?: prefs.getString(LEGACY_MODE, null)) {
            ConnectionMode.WIFI.name -> ConnectionMode.WIFI
            else -> ConnectionMode.BLUETOOTH
        }
    )
    val mode: StateFlow<ConnectionMode> = _mode

    val activeTransport: StateFlow<InputTransportManager> = mode.map { transport(it) }
        .stateIn(scope, SharingStarted.Eagerly, transport(_mode.value))

    val connectionState: StateFlow<TransportState> = combine(mode, bluetooth.state, wifi.state) { m, bt, wf ->
        if (m == ConnectionMode.BLUETOOTH) bt else wf
    }.stateIn(scope, SharingStarted.Eagerly, transport(_mode.value).state.value)

    val statusMessage: StateFlow<String> = combine(mode, bluetooth.statusMessage, wifi.statusMessage) { m, bt, wf ->
        if (m == ConnectionMode.BLUETOOTH) bt else wf
    }.stateIn(scope, SharingStarted.Eagerly, transport(_mode.value).statusMessage.value)

    val currentTarget: StateFlow<TransportTarget?> = combine(mode, bluetooth.currentTarget, wifi.currentTarget) { m, bt, wf ->
        if (m == ConnectionMode.BLUETOOTH) bt else wf
    }.stateIn(scope, SharingStarted.Eagerly, transport(_mode.value).currentTarget.value)

    init {
        for (connectionMode in ConnectionMode.entries) {
            scope.launch {
                transport(connectionMode).state.collect { state ->
                    if (state == TransportState.CONNECTED) {
                        val target = transport(connectionMode).currentTarget.value ?: return@collect
                        if (ConnectionPolicy.validTarget(connectionMode, target)) onConnected(connectionMode, target)
                    }
                }
            }
        }
        scope.launch {
            while (true) {
                delay(1_000)
                ConnectionMode.entries.forEach { retry(it) }
                updateService()
            }
        }
        restore()
    }

    fun setMode(selected: ConnectionMode) {
        if (_mode.value == selected) return
        if (_mode.value == ConnectionMode.BLUETOOTH && bluetooth.state.value == TransportState.SCANNING) bluetooth.stopDiscovery()
        if (_mode.value == ConnectionMode.WIFI && wifi.state.value == TransportState.SCANNING) wifi.stopDiscovery()
        _mode.value = selected
        prefs.edit().putString(SELECTED_MODE, selected.name).apply()
        // Switching input modes never disconnects either session.
    }

    fun transport(selected: ConnectionMode = _mode.value): InputTransportManager = when (selected) {
        ConnectionMode.BLUETOOTH -> bluetooth
        ConnectionMode.WIFI -> wifi
    }

    fun discover() {
        keepAliveFor(20_000)
        scope.launch {
            try {
                transport().discover()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "discovery failed", e)
            }
        }
    }

    /** Keep the foreground service alive while Android's 5-minute pairing window is open. */
    fun pairingMode() = keepAliveFor(300_000)

    private fun keepAliveFor(duration: Long) {
        synchronized(lock) { serviceUntil = maxOf(serviceUntil, now() + duration) }
        updateService()
    }

    fun connect(target: TransportTarget, selected: ConnectionMode = _mode.value) {
        if (!ConnectionPolicy.validTarget(selected, target)) return
        setMode(selected)
        val oldJob = synchronized(lock) {
            val old = jobs[selected]
            desired[selected] = target
            attempts[selected] = 0
            nextRetryAt[selected] = 0L
            attemptStartedAt[selected] = null
            old
        }
        oldJob?.cancel()
        updateService()
        launch(selected, target)
    }

    fun disconnect(selected: ConnectionMode = _mode.value) {
        val oldJob = synchronized(lock) {
            val old = jobs.remove(selected)
            desired.remove(selected)
            attempts.remove(selected)
            nextRetryAt.remove(selected)
            attemptStartedAt.remove(selected)
            clearSaved(selected)
            old
        }
        oldJob?.cancel()
        transport(selected).disconnect()
        updateService()
    }

    fun disconnectAll() {
        synchronized(lock) { serviceUntil = 0L }
        ConnectionMode.entries.forEach { disconnect(it) }
    }

    fun cancelPairing() {
        disconnect(ConnectionMode.WIFI)
        wifi.cancelPairing()
    }

    fun submitPairingCode(code: String) = wifi.submitPairingCode(code)

    fun connectLaptop() {
        val target = TransportTarget(
            id = "bridge",
            name = context.getString(R.string.vm_02),
            kind = DeviceKind.LAPTOP,
            host = "local"
        )
        connect(target, ConnectionMode.WIFI)
    }

    /** Resume is a hint to retry immediately, never a reason to tear down a healthy link. */
    fun onAppResumed() {
        ConnectionMode.entries.forEach { retry(it, force = true) }
        updateService()
    }

    /** Called on service recreation as well as first application use. */
    fun restore() {
        synchronized(lock) {
            if (restored) return
            restored = true
            migrateLegacy()
            for (selected in ConnectionMode.entries) {
                val target = decodeTarget(prefs.getString(sessionKey(selected), null)) ?: continue
                if (!ConnectionPolicy.validTarget(selected, target)) continue
                desired[selected] = target
                nextRetryAt[selected] = 0L
            }
        }
        updateService()
        scope.launch {
            delay(700)
            ConnectionMode.entries.forEach { retry(it, force = true) }
        }
    }

    private fun onConnected(selected: ConnectionMode, target: TransportTarget) {
        val remember = synchronized(lock) {
            val expected = desired[selected]
            if (expected != null && expected.id != target.id) return
            desired[selected] = target // also covers a host that connected to us after scanning
            attempts[selected] = 0
            nextRetryAt[selected] = 0L
            attemptStartedAt[selected] = null
            true
        }
        if (remember) {
            prefs.edit().putString(sessionKey(selected), encodeTarget(target)).apply()
            updateService()
        }
    }

    private fun retry(selected: ConnectionMode, force: Boolean = false) {
        val time = now()
        val (target, shouldStart) = synchronized(lock) {
            val target = desired[selected] ?: return
            val state = transport(selected).state.value
            val started = attemptStartedAt[selected]
            val due = nextRetryAt[selected] ?: 0L
            val needsUser = selected == ConnectionMode.WIFI && pairingNeedsUser()
            val can = ConnectionPolicy.canRetry(
                state, true, needsUser, time, due, started, ConnectionPolicy.connectTimeoutMs(selected)
            )
            val immediately = force && !needsUser && state != TransportState.CONNECTED &&
                state != TransportState.SCANNING && (state != TransportState.CONNECTING ||
                started != null && time - started >= ConnectionPolicy.connectTimeoutMs(selected))
            target to (can || immediately)
        }
        if (shouldStart) launch(selected, target)
    }

    private fun launch(selected: ConnectionMode, target: TransportTarget) {
        val time = now()
        val previous = synchronized(lock) {
            if (desired[selected] != target) return
            val state = transport(selected).state.value
            if (state == TransportState.CONNECTED && transport(selected).currentTarget.value?.id == target.id) return
            val old = jobs[selected]
            // Do not replace an in-flight attempt unless it timed out or the user tapped again.
            if (old?.isActive == true && state == TransportState.CONNECTING &&
                selected == ConnectionMode.WIFI && pairingNeedsUser()
            ) return
            val failures = attempts[selected] ?: 0
            attempts[selected] = failures + 1
            nextRetryAt[selected] = time + ConnectionPolicy.retryDelayMs(failures + 1)
            attemptStartedAt[selected] = time
            jobs[selected] = scope.launch(Dispatchers.IO) {
                try {
                    transport(selected).connect(target)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w(TAG, "$selected connect failed: ${e.message}")
                }
            }
            old
        }
        if (previous?.isActive == true) previous.cancel()
    }

    private fun pairingNeedsUser(): Boolean =
        wifi.tvClient.reachedCodePrompt ||
            wifi.pairingState.value == com.hidbridge.app.wifi.AndroidTvRemoteClient.SessionState.WAITING_CODE

    private fun updateService() {
        val needed = synchronized(lock) {
            desired.isNotEmpty() || serviceUntil > now() ||
                bluetooth.state.value == TransportState.CONNECTED || wifi.state.value == TransportState.CONNECTED
        }
        ConnectionService.sync(context, needed)
    }

    private fun sessionKey(selected: ConnectionMode) = "session_${selected.name}"

    private fun migrateLegacy() {
        if (prefs.getInt(SCHEMA, 0) >= 2) return
        val legacyMode = when (prefs.getString(LEGACY_MODE, null)) {
            ConnectionMode.BLUETOOTH.name -> ConnectionMode.BLUETOOTH
            ConnectionMode.WIFI.name -> ConnectionMode.WIFI
            else -> null
        }
        val target = decodeTarget(prefs.getString(LEGACY_TARGET, null))
        val editor = prefs.edit().putInt(SCHEMA, 2).remove(LEGACY_TARGET)
        if (legacyMode != null && target != null && ConnectionPolicy.validTarget(legacyMode, target)) {
            editor.putString(sessionKey(legacyMode), encodeTarget(target))
        }
        editor.apply()
    }

    private fun clearSaved(selected: ConnectionMode) {
        val editor = prefs.edit().remove(sessionKey(selected))
        if (prefs.getString(LEGACY_MODE, null) == selected.name) editor.remove(LEGACY_TARGET)
        editor.apply()
    }

    private fun encodeTarget(target: TransportTarget): String = JSONObject().apply {
        put("id", target.id)
        put("name", target.name)
        put("kind", target.kind.name)
        target.address?.let { put("address", it) }
        target.host?.let { put("host", it) }
        target.port?.let { put("port", it) }
    }.toString()

    private fun decodeTarget(raw: String?): TransportTarget? = try {
        if (raw.isNullOrBlank()) null else JSONObject(raw).run {
            TransportTarget(
                id = getString("id"), name = getString("name"), kind = DeviceKind.valueOf(getString("kind")),
                address = if (has("address")) getString("address") else null,
                host = if (has("host")) getString("host") else null,
                port = if (has("port")) getInt("port") else null
            )
        }
    } catch (e: Exception) {
        Log.w(TAG, "invalid saved session", e)
        null
    }

    private fun now() = (System.nanoTime() - clockOrigin) / 1_000_000
}
