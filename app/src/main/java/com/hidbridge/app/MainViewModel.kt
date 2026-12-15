package com.hidbridge.app

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hidbridge.app.data.SnippetEntity
import com.hidbridge.app.data.SnippetsRepository
import android.content.Context
import com.hidbridge.app.hid.HidDescriptor
import com.hidbridge.app.hid.HidKeymapTranslator
import com.hidbridge.app.transport.ConnectionMode
import com.hidbridge.app.transport.InputTransportManager
import com.hidbridge.app.transport.TransportState
import com.hidbridge.app.transport.TransportTarget
import com.hidbridge.app.update.AppUpdater
import com.hidbridge.app.wifi.AndroidTvRemoteClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Single source of truth for the whole UI: connection modes, transports,
 * snippet database, keyboard composition buffer, touchpad settings and the
 * auto-updater.
 *
 * The application-scoped connection controller owns the transports so an
 * Activity recreation never disconnects them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        private const val TAG = "MainViewModel"
    }

    // Transports live in the Application, not in this ViewModel: an Activity
    // recreation or the system closing the UI must never tear down a session.
    private val connections = (app as HidBridgeApp).connections
    val bluetooth = connections.bluetooth
    val wifi = connections.wifi
    val mode = connections.mode
    val activeTransport = connections.activeTransport
    val connectionState = connections.connectionState
    val statusMessage = connections.statusMessage
    val currentTarget = connections.currentTarget

    fun setMode(mode: ConnectionMode) = connections.setMode(mode)
    fun discover() = connections.discover()
    fun pairingMode() = connections.pairingMode()
    fun connect(target: TransportTarget) = connections.connect(target)
    fun disconnect() = connections.disconnect()
    fun disconnectAll() = connections.disconnectAll()
    fun connectLaptopWithoutBluetooth() = connections.connectLaptop()
    fun submitPairingCode(code: String) = connections.submitPairingCode(code)
    fun cancelPairing() = connections.cancelPairing()

    private fun currentTransport(): InputTransportManager = connections.transport()

    // ------------------------------------------------------------------
    // Snippets
    // ------------------------------------------------------------------
    val snippetsRepo = SnippetsRepository.fromContext(app)

    val snippets: StateFlow<List<SnippetEntity>> = snippetsRepo.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _snippetQuery = MutableStateFlow("")
    val snippetQuery: StateFlow<String> = _snippetQuery

    val searchedSnippets: StateFlow<List<SnippetEntity>> = _snippetQuery
        .flatMapLatest { q ->
            if (q.isBlank()) snippetsRepo.observeAll() else snippetsRepo.observeSearch(q)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setSnippetQuery(q: String) {
        _snippetQuery.value = q
    }

    fun saveSnippet(trigger: String, expansion: String) {
        viewModelScope.launch {
            try {
                snippetsRepo.save(SnippetEntity(trigger = trigger.trim(), expansion = expansion))
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "save rejected: ${e.message}")
                _toast.value = e.message ?: appCtx.getString(R.string.vm_03)
            }
        }
    }

    fun deleteSnippet(snippet: SnippetEntity) {
        viewModelScope.launch { snippetsRepo.delete(snippet) }
    }

    fun exportSnippets(onDone: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val json = snippetsRepo.exportJson()
                onDone(json)
            } catch (e: Exception) {
                _toast.value = appCtx.getString(R.string.vm_04, e.message)
            }
        }
    }

    fun importSnippets(uri: android.net.Uri, onDone: (Int) -> Unit) {
        viewModelScope.launch {
            try {
                val n = snippetsRepo.importFrom(uri, getApplication())
                _toast.value = appCtx.getString(R.string.vm_05, n)
                onDone(n)
            } catch (e: Exception) {
                _toast.value = appCtx.getString(R.string.vm_06, e.message)
            }
        }
    }

    // ------------------------------------------------------------------
    // Keyboard composition (buffer + instant snippet suggestions)
    // ------------------------------------------------------------------
    private val _keyboardLang = MutableStateFlow(HidKeymapTranslator.TargetLayout.ENGLISH)
    val keyboardLang: StateFlow<HidKeymapTranslator.TargetLayout> = _keyboardLang

    private val _autoSwitchLayout = MutableStateFlow(true)
    val autoSwitchLayout: StateFlow<Boolean> = _autoSwitchLayout

    private val _buffer = MutableStateFlow("")
    val buffer: StateFlow<String> = _buffer

    val suggestions: StateFlow<List<SnippetEntity>> = _buffer
        .flatMapLatest { b ->
            if (b.isEmpty()) flowOf(emptyList())
            else snippetsRepo.observeMatchSuffix(b)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), emptyList())

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast

    fun consumeToast() {
        _toast.value = null
    }

    /** Switches the composing language; optionally tells the host to switch too. */
    fun toggleKeyboardLang() {
        val next = when (_keyboardLang.value) {
            HidKeymapTranslator.TargetLayout.ENGLISH -> HidKeymapTranslator.TargetLayout.ARABIC
            HidKeymapTranslator.TargetLayout.ARABIC -> HidKeymapTranslator.TargetLayout.ENGLISH
        }
        _keyboardLang.value = next
        when (mode.value) {
            ConnectionMode.BLUETOOTH -> {
                bluetooth.targetLayout = next
                if (_autoSwitchLayout.value && bluetooth.isRegistered.value) {
                    // Alt+Shift — the shortcut Windows/Linux TVs also accept.
                    bluetooth.sendModifiers(
                        HidKeymapTranslator.Special.ALT_SHIFT_MODIFIERS,
                        holdMs = 150
                    )
                }
            }
            ConnectionMode.WIFI -> {
                if (_autoSwitchLayout.value && wifi.state.value == TransportState.CONNECTED) {
                    wifi.sendLayoutSwitch(winSpace = true)
                }
            }
        }
    }

    fun setAutoSwitchLayout(enabled: Boolean) {
        _autoSwitchLayout.value = enabled
    }

    /** Appends one composed character (from the on-screen keyboard). */
    fun typeChar(text: String) {
        if (_buffer.value.length < 2_000) {
            _buffer.value += text
        }
    }

    fun backspace() {
        val b = _buffer.value
        if (b.isEmpty()) return
        // Drop the whole ligature when present.
        val cut = when {
            b.length >= 2 && b.takeLast(2) in setOf("لا", "لأ", "لإ", "لآ") -> 2
            else -> 1
        }
        _buffer.value = b.dropLast(cut)
    }

    fun clearBuffer() {
        _buffer.value = ""
    }

    /**
     * Commits the buffer to the target device.
     * When the tail matches a snippet trigger the trigger is replaced by its
     * expansion and the whole text goes out **in one batch** (per the
     * spec: press the suggestion or Space to expand).
     *
     * @param commitChar appended after the (possibly expanded) text, e.g. " " or "\n".
     * @param expand false sends the buffer verbatim (explicit send button).
     */
    fun commitBuffer(commitChar: String = "", expand: Boolean = true) {
        val raw = _buffer.value
        if (raw.isEmpty() && commitChar.isEmpty()) return
        viewModelScope.launch {
            val match = if (expand) snippetsRepo.matchSuffix(raw) else null
            val text = when {
                match != null -> raw.dropLast(match.trigger.length) + match.expansion + commitChar
                else -> raw + commitChar
            }
            sendText(text)
            if (match != null) {
                snippetsRepo.incrementUsage(match.id)
            }
            _buffer.value = ""
        }
    }

    /** Tapping an instant suggestion: expand that snippet and send now. */
    fun applySuggestion(snippet: SnippetEntity) {
        val raw = _buffer.value
        viewModelScope.launch {
            val text = if (raw.endsWith(snippet.trigger)) {
                raw.dropLast(snippet.trigger.length) + snippet.expansion
            } else {
                snippet.expansion
            }
            sendText(text)
            snippetsRepo.incrementUsage(snippet.id)
            _buffer.value = ""
        }
    }

    /** Sends [text] through the active pipe (never expands). */
    fun sendText(text: String) {
        if (text.isEmpty()) return
        currentTransport().sendText(text)
    }

    // ------------------------------------------------------------------
    // Touchpad
    // ------------------------------------------------------------------
    private val _mouseSensitivity = MutableStateFlow(1.0f)
    val mouseSensitivity: StateFlow<Float> = _mouseSensitivity

    fun setMouseSensitivity(value: Float) {
        _mouseSensitivity.value = value.coerceIn(0.2f, 3.0f)
    }

    private var mouseRemainderX = 0f
    private var mouseRemainderY = 0f

    /** Relative pointer motion from the touchpad (sensitivity already applied). */
    fun moveMouse(dx: Float, dy: Float) {
        // Keep the sub-pixel remainder: without it a slow drag at low
        // sensitivity only produced a whole event every few frames (stutter).
        mouseRemainderX = (mouseRemainderX + dx).coerceIn(-40f, 40f)
        mouseRemainderY = (mouseRemainderY + dy).coerceIn(-40f, 40f)
        val ix = mouseRemainderX.toInt()
        val iy = mouseRemainderY.toInt()
        mouseRemainderX -= ix
        mouseRemainderY -= iy
        if (ix == 0 && iy == 0) return
        when (mode.value) {
            ConnectionMode.BLUETOOTH -> bluetooth.enqueueMouseMove(ix, iy)
            ConnectionMode.WIFI -> wifi.enqueueDpadMove(ix, iy)
        }
    }

    /** Left/right/middle click. */
    fun clickMouse(buttonBit: Int) {
        when (mode.value) {
            ConnectionMode.BLUETOOTH -> bluetooth.sendMouseTap(buttonBit)
            ConnectionMode.WIFI -> viewModelScope.launch {
                wifi.sendMouseReport(buttonBit, 0, 0, 0)
                wifi.sendMouseReport(0, 0, 0, 0)
            }
        }
    }

    /** Vertical scroll steps from a two-finger drag. */
    fun wheel(steps: Int) {
        if (steps == 0) return
        when (mode.value) {
            ConnectionMode.BLUETOOTH -> bluetooth.enqueueMouseMove(0, 0, steps)
            ConnectionMode.WIFI -> viewModelScope.launch {
                wifi.sendMouseReport(0, 0, 0, steps)
            }
        }
    }

    /** Sends one translated key stroke (arrows, OK, back, menu…). */
    fun pressKeyStroke(stroke: HidKeymapTranslator.KeyStroke) {
        when (mode.value) {
            ConnectionMode.BLUETOOTH -> bluetooth.sendKeyStroke(stroke.usage, stroke.shift)
            ConnectionMode.WIFI -> viewModelScope.launch {
                wifi.sendKeyStroke(stroke.usage, stroke.shift)
            }
        }
    }

    /** Sends one consumer-control bit (volume, media, home, back…). */
    fun sendConsumerBit(position: Int) {
        when (mode.value) {
            ConnectionMode.BLUETOOTH -> bluetooth.sendConsumerTap(position)
            ConnectionMode.WIFI -> viewModelScope.launch {
                wifi.sendConsumerReport(1 shl position)
            }
        }
    }

    /**
     * Advanced TV keys (source / power / guide / info / settings / search).
     * Wi-Fi mode sends the real Android keycode; Bluetooth mode maps to the
     * closest HID equivalent (or no-ops when the HID spec has none).
     */
    fun pressTvKey(keyCode: Int) {
        when (mode.value) {
            ConnectionMode.WIFI -> viewModelScope.launch { wifi.sendKeyCode(keyCode) }
            ConnectionMode.BLUETOOTH -> {
                // The ordinary-remote keys ride the consumer report: the
                // kernel maps them to KEY_POWER / KEY_INFO / KEY_VIDEO_NEXT /
                // KEY_CONTROLPANEL, and Generic.kl maps those onto Android.
                val bit = when (keyCode) {
                    AndroidTvRemoteClient.Key.POWER -> HidDescriptor.Consumer.POWER
                    AndroidTvRemoteClient.Key.INFO -> HidDescriptor.Consumer.INFO
                    AndroidTvRemoteClient.Key.TV_INPUT -> HidDescriptor.Consumer.VIDEO_NEXT
                    AndroidTvRemoteClient.Key.SETTINGS -> HidDescriptor.Consumer.SETTINGS
                    else -> -1
                }
                if (bit >= 0) {
                    bluetooth.sendConsumerTap(bit)
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Auto-update
    // ------------------------------------------------------------------
    /** Application context for string resources inside non-composable code. */
    private val appCtx: Context get() = getApplication<Application>()

    val updater = AppUpdater(app)

    data class UpdateState(
        val checking: Boolean = false,
        val available: AppUpdater.UpdateInfo? = null,
        val downloading: Int? = null,
        val error: String? = null,
        /** True once the user asked to install — lets ON_RESUME continue. */
        val pendingInstall: Boolean = false,
        /** The apkUrl whose download completed and passed validation. */
        val downloadedUrl: String? = null
    )

    private val _updateState = MutableStateFlow(UpdateState())
    val updateState: StateFlow<UpdateState> = _updateState

    /** Called once when the app starts — fully automatic update check. */
    fun checkForUpdates() {
        if (_updateState.value.checking || _updateState.value.available != null) return
        viewModelScope.launch {
            _updateState.value = UpdateState(checking = true)
            val info = updater.checkForUpdate()
            _updateState.value = UpdateState(available = info)
            if (info != null) {
                _toast.value = appCtx.getString(R.string.vm_11, info.version)
            }
        }
    }

    fun downloadUpdate() {
        val info = _updateState.value.available ?: return
        if (_updateState.value.downloading != null) return
        // Gate on the "install unknown apps" permission BEFORE downloading —
        // otherwise the user downloads ~13 MB and only then gets thrown into
        // Settings, which read as "the update doesn't install".
        if (!updater.canInstall()) {
            _updateState.value = _updateState.value.copy(
                pendingInstall = true,
                downloadedUrl = null,
                error = appCtx.getString(R.string.vm_12) +
                    appCtx.getString(R.string.vm_13)
            )
            updater.openInstallPermission()
            return
        }
        viewModelScope.launch {
            try {
                _updateState.value = _updateState.value.copy(
                    downloading = 0, error = null, pendingInstall = true
                )
                // A validated file for THIS release may already be on disk
                // (e.g. the user dismissed the installer) — skip the download.
                val cached = _updateState.value.downloadedUrl == info.apkUrl &&
                    AppUpdater.isValidApk(updater.downloadedFile())
                if (!cached) {
                    updater.download(info.apkUrl).collect { pct ->
                        _updateState.value = _updateState.value.copy(downloading = pct)
                    }
                    _updateState.value = _updateState.value.copy(downloadedUrl = info.apkUrl)
                }
                launchInstaller(info.apkUrl)
            } catch (e: Exception) {
                Log.w(TAG, "update download failed", e)
                _updateState.value = _updateState.value.copy(
                    downloading = null,
                    error = appCtx.getString(
                        R.string.vm_14,
                        e.message ?: appCtx.getString(R.string.vm_net)
                    )
                )
            }
        }
    }

    /** Hands a validated download to the system installer. */
    private fun launchInstaller(expectedUrl: String) {
        if (_updateState.value.downloadedUrl != expectedUrl) return
        val file = updater.downloadedFile()
        if (!AppUpdater.isValidApk(file)) {
            _updateState.value = _updateState.value.copy(
                downloading = null,
                downloadedUrl = null,
                error = appCtx.getString(R.string.vm_15)
            )
            return
        }
        try {
            updater.install(file)
            _updateState.value = _updateState.value.copy(
                downloading = null,
                available = null,
                pendingInstall = false,
                downloadedUrl = null,
                error = null
            )
        } catch (e: Exception) {
            Log.w(TAG, "installer launch failed", e)
            _updateState.value = _updateState.value.copy(
                downloading = null,
                error = appCtx.getString(
                    R.string.vm_16,
                    e.message ?: appCtx.getString(R.string.cn_23)
                ) + appCtx.getString(R.string.vm_17)
            )
        }
    }

    /**
     * Called from ON_RESUME: if an install was requested and everything is
     * ready (permission granted after the Settings detour, APK on disk),
     * continue the install without making the user tap again.
     */
    fun onAppResumed() {
        connections.onAppResumed()
        val state = _updateState.value
        val info = state.available ?: return
        if (!state.pendingInstall || state.downloading != null) return
        if (!updater.canInstall()) return
        if (state.downloadedUrl == info.apkUrl) launchInstaller(info.apkUrl)
        else downloadUpdate()
    }

    /** Fallback: open the release asset in the browser (own loader/installer). */
    fun openUpdateInBrowser() {
        val url = _updateState.value.available?.apkUrl ?: return
        try {
            updater.openInBrowser(url)
        } catch (e: Exception) {
            Log.w(TAG, "open browser failed", e)
            _updateState.value = _updateState.value.copy(
                error = appCtx.getString(R.string.vm_18)
            )
        }
    }

    fun dismissUpdate() {
        _updateState.value = _updateState.value.copy(available = null)
    }

    // Connection cleanup is intentionally NOT tied to onCleared(): a
    // configuration change or closing the UI must not close a live session.
}
