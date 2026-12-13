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
import com.hidbridge.app.ir.IrBrands
import com.hidbridge.app.ir.IrEncoder
import com.hidbridge.app.ir.IrKey
import com.hidbridge.app.ir.IrSweep
import com.hidbridge.app.ir.IrTransmitter
import com.hidbridge.app.transport.BluetoothHidTransport
import com.hidbridge.app.transport.DeviceKind
import com.hidbridge.app.transport.InputTransportManager
import com.hidbridge.app.transport.TransportState
import com.hidbridge.app.transport.TransportTarget
import com.hidbridge.app.transport.WifiZeroInstallTransport
import com.hidbridge.app.update.AppUpdater
import com.hidbridge.app.wifi.AndroidTvRemoteClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Single source of truth for the whole UI: connection modes, transports,
 * snippet database, keyboard composition buffer, touchpad settings and the
 * auto-updater.
 *
 * All transports are released in [onCleared] (Bluetooth profile proxy, TV
 * sockets, Ktor bridge) so nothing leaks when the Activity dies.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        private const val TAG = "MainViewModel"
    }

    // ------------------------------------------------------------------
    // Transports
    // ------------------------------------------------------------------
    val bluetooth = BluetoothHidTransport(app)
    val wifi = WifiZeroInstallTransport(app)

    enum class Mode { BLUETOOTH, WIFI }

    private val _mode = MutableStateFlow(Mode.BLUETOOTH)
    val mode: StateFlow<Mode> = _mode

    val activeTransport: StateFlow<InputTransportManager> = _mode.map { m ->
        when (m) {
            Mode.BLUETOOTH -> bluetooth
            Mode.WIFI -> wifi
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, bluetooth)

    val connectionState: StateFlow<TransportState> =
        combine(_mode, bluetooth.state, wifi.state) { m, bt, wf ->
            if (m == Mode.BLUETOOTH) bt else wf
        }.stateIn(viewModelScope, SharingStarted.Eagerly, TransportState.DISCONNECTED)

    val statusMessage: StateFlow<String> =
        combine(_mode, bluetooth.statusMessage, wifi.statusMessage) { m, bt, wf ->
            if (m == Mode.BLUETOOTH) bt else wf
        }.stateIn(viewModelScope, SharingStarted.Eagerly, "غير متصل")

    val currentTarget: StateFlow<TransportTarget?> =
        combine(_mode, bluetooth.currentTarget, wifi.currentTarget) { m, bt, wf ->
            if (m == Mode.BLUETOOTH) bt else wf
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setMode(mode: Mode) {
        if (_mode.value == mode) return
        // Leaving a mode is a user decision — never auto-reconnect the pipe
        // we are about to tear down.
        userStopped = true
        desiredTarget = null
        // Only disconnect the pipe we are leaving — full teardown (profile
        // proxies, sockets, NSD, bridge) happens in onCleared(). This keeps
        // switching between modes instant and safe.
        when (mode) {
            Mode.WIFI -> bluetooth.disconnect()
            Mode.BLUETOOTH -> {
                wifi.disconnect()
                wifi.discovery.stop()
            }
        }
        _mode.value = mode
    }

    // ------------------------------------------------------------------
    // Session restore + automatic reconnect
    //
    // Leaving the app used to drop the link with nothing to bring it back.
    // The last connected target is persisted the moment we reach CONNECTED,
    // restored on the next launch, and re-tried with backoff after any
    // unexpected drop (user-initiated disconnects stay silent).
    // ------------------------------------------------------------------
    private val sessionPrefs = app.getSharedPreferences("hidbridge_session", Context.MODE_PRIVATE)
    private var desiredTarget: TransportTarget? = null
    private var reconnectAttempts = 0
    private var userStopped = false

    init {
        // Persist the last working session.
        viewModelScope.launch {
            combine(_mode, currentTarget, connectionState) { m, t, s -> Triple(m, t, s) }
                .collect { (mode, target, state) ->
                    if (state == TransportState.CONNECTED && target != null) {
                        reconnectAttempts = 0
                        sessionPrefs.edit()
                            .putString("mode", mode.name)
                            .putString("target", encodeTarget(target))
                            .apply()
                    }
                }
        }

        // Reconnect automatically after an unexpected drop.
        viewModelScope.launch {
            connectionState.collect { state ->
                if (state != TransportState.DISCONNECTED ||
                    userStopped || desiredTarget == null
                ) return@collect
                if (++reconnectAttempts > 6) return@collect
                kotlinx.coroutines.delay(1_500L * reconnectAttempts)
                val target = desiredTarget ?: return@collect
                if (!userStopped && connectionState.value == TransportState.DISCONNECTED) {
                    currentTransport().connect(target)
                }
            }
        }

        restoreLastSession()
    }

    /** Re-establishes the previous session after a process death. */
    private fun restoreLastSession() {
        val savedMode = sessionPrefs.getString("mode", null) ?: return
        val savedTarget = decodeTarget(sessionPrefs.getString("target", null)) ?: return
        val mode = when (savedMode) {
            Mode.BLUETOOTH.name -> Mode.BLUETOOTH
            Mode.WIFI.name -> Mode.WIFI
            else -> return
        }
        // Bluetooth targets carry a MAC in `address`; Wi-Fi targets carry a
        // host (TV IP or "local" for the bridge) — kind is not the discriminator.
        if (mode == Mode.BLUETOOTH && savedTarget.address == null) return
        if (mode == Mode.WIFI && savedTarget.address != null) return
        _mode.value = mode
        desiredTarget = savedTarget
        userStopped = false
        viewModelScope.launch {
            kotlinx.coroutines.delay(700)
            if (connectionState.value == TransportState.DISCONNECTED) connect(savedTarget)
        }
    }

    private fun encodeTarget(target: TransportTarget): String = try {
        org.json.JSONObject().apply {
            put("id", target.id)
            put("name", target.name)
            put("kind", target.kind.name)
            target.address?.let { put("address", it) }
            target.host?.let { put("host", it) }
            target.port?.let { put("port", it) }
        }.toString()
    } catch (e: Exception) {
        ""
    }

    private fun decodeTarget(raw: String?): TransportTarget? {
        if (raw.isNullOrEmpty()) return null
        return try {
            val json = org.json.JSONObject(raw)
            TransportTarget(
                id = json.getString("id"),
                name = json.getString("name"),
                kind = DeviceKind.valueOf(json.getString("kind")),
                address = if (json.has("address")) json.getString("address") else null,
                host = if (json.has("host")) json.getString("host") else null,
                port = if (json.has("port")) json.getInt("port") else null,
            )
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------
    // Infrared (IR) remote — fully offline, needs only an IR blaster.
    // ------------------------------------------------------------------
    private val ir = IrTransmitter(app)
    private val _irAvailable = MutableStateFlow(ir.isAvailable)
    val irAvailable: StateFlow<Boolean> = _irAvailable
    val irCarrierInfo: String get() = ir.carrierInfo

    private val _irBrandIndex = MutableStateFlow(
        sessionPrefs.getInt("ir_brand", 0).coerceIn(0, IrBrands.ALL.lastIndex)
    )
    val irBrandIndex: StateFlow<Int> = _irBrandIndex

    private val _irMessage = MutableStateFlow<String?>(null)
    val irMessage: StateFlow<String?> = _irMessage

    private val _irSweepRunning = MutableStateFlow(false)
    val irSweepRunning: StateFlow<Boolean> = _irSweepRunning
    private var sweepJob: kotlinx.coroutines.Job? = null

    fun selectIrBrand(index: Int) {
        val safe = index.coerceIn(0, IrBrands.ALL.lastIndex)
        _irBrandIndex.value = safe
        sessionPrefs.edit().putInt("ir_brand", safe).apply()
    }

    fun sendIrKey(key: IrKey) {
        val brand = IrBrands.ALL[_irBrandIndex.value]
        val signal = brand.signals[key]
        if (signal == null) {
            _irMessage.value = "«${key.label}» غير متاح في ماركة ${brand.name}"
            return
        }
        if (!_irAvailable.value) {
            _irMessage.value = "الهاتف بدون مستشعر أشعة IR — لا يمكن الإرسال"
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            ir.transmit(IrEncoder.encode(signal)).fold(
                onSuccess = { msg -> _irMessage.value = msg },
                onFailure = { e ->
                    _irMessage.value = "فشل الإرسال: ${e.message ?: "خطأ غير معروف"}"
                }
            )
        }
    }

    /** Walks every distinct power code until stopped — the "does my TV react?" test. */
    fun toggleIrSweep() {
        if (sweepJob?.isActive == true) {
            sweepJob?.cancel()
            sweepJob = null
            _irSweepRunning.value = false
            _irMessage.value = "تم إيقاف الاختبار التلقائي"
            return
        }
        if (!_irAvailable.value) {
            _irMessage.value = "الهاتف بدون مستشعر أشعة IR — الاختبار غير متاح"
            return
        }
        _irSweepRunning.value = true
        sweepJob = viewModelScope.launch {
            val items = IrSweep.ITEMS
            try {
                items.forEachIndexed { index, (name, signal) ->
                    _irMessage.value = "اختبار ${index + 1}/${items.size} — $name"
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        ir.transmit(IrEncoder.encode(signal))
                    }
                    kotlinx.coroutines.delay(1_300)
                }
                _irMessage.value = "انتهى الاختبار — لو لم يستجب التلفاز جرّب ماركة أخرى"
            } finally {
                _irSweepRunning.value = false
            }
        }
    }

    fun discover() {
        viewModelScope.launch {
            when (_mode.value) {
                Mode.BLUETOOTH -> bluetooth.discover()
                Mode.WIFI -> wifi.discover()
            }
        }
    }

    /** Reads the pipe directly from [_mode] — avoids stateIn propagation races. */
    private fun currentTransport(): InputTransportManager =
        when (_mode.value) {
            Mode.BLUETOOTH -> bluetooth
            Mode.WIFI -> wifi
        }

    fun connect(target: TransportTarget) {
        val transport = currentTransport()
        desiredTarget = target
        userStopped = false
        reconnectAttempts = 0
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            transport.connect(target)
        }
    }

    fun disconnect() {
        userStopped = true
        desiredTarget = null
        currentTransport().disconnect()
    }

    /** Convenience targets used by the Connection Hub quick actions. */
    fun connectLaptopWithoutBluetooth() {
        val target = TransportTarget(
            id = "bridge",
            name = "جسر المتصفح (Laptop)",
            kind = DeviceKind.LAPTOP,
            host = "local"
        )
        _mode.value = Mode.WIFI
        connect(target)
    }

    fun submitPairingCode(code: String) = wifi.submitPairingCode(code)
    fun cancelPairing() = wifi.cancelPairing()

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
                _toast.value = e.message ?: "تحقق من البيانات"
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
                _toast.value = "فشل التصدير: ${e.message}"
            }
        }
    }

    fun importSnippets(uri: android.net.Uri, onDone: (Int) -> Unit) {
        viewModelScope.launch {
            try {
                val n = snippetsRepo.importFrom(uri, getApplication())
                _toast.value = "تم استيراد $n اختصار"
                onDone(n)
            } catch (e: Exception) {
                _toast.value = "فشل الاستيراد: ${e.message}"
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
        when (_mode.value) {
            Mode.BLUETOOTH -> {
                bluetooth.targetLayout = next
                if (_autoSwitchLayout.value && bluetooth.isRegistered.value) {
                    // Alt+Shift — the shortcut Windows/Linux TVs also accept.
                    bluetooth.sendModifiers(
                        HidKeymapTranslator.Special.ALT_SHIFT_MODIFIERS,
                        holdMs = 150
                    )
                }
            }
            Mode.WIFI -> {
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
        when (_mode.value) {
            Mode.BLUETOOTH -> bluetooth.enqueueMouseMove(ix, iy)
            Mode.WIFI -> wifi.enqueueDpadMove(ix, iy)
        }
    }

    /** Left/right/middle click. */
    fun clickMouse(buttonBit: Int) {
        when (_mode.value) {
            Mode.BLUETOOTH -> bluetooth.sendMouseTap(buttonBit)
            Mode.WIFI -> viewModelScope.launch {
                wifi.sendMouseReport(buttonBit, 0, 0, 0)
                wifi.sendMouseReport(0, 0, 0, 0)
            }
        }
    }

    /** Vertical scroll steps from a two-finger drag. */
    fun wheel(steps: Int) {
        if (steps == 0) return
        when (_mode.value) {
            Mode.BLUETOOTH -> bluetooth.enqueueMouseMove(0, 0, steps)
            Mode.WIFI -> viewModelScope.launch {
                wifi.sendMouseReport(0, 0, 0, steps)
            }
        }
    }

    /** Sends one translated key stroke (arrows, OK, back, menu…). */
    fun pressKeyStroke(stroke: HidKeymapTranslator.KeyStroke) {
        when (_mode.value) {
            Mode.BLUETOOTH -> bluetooth.sendKeyStroke(stroke.usage, stroke.shift)
            Mode.WIFI -> viewModelScope.launch {
                wifi.sendKeyStroke(stroke.usage, stroke.shift)
            }
        }
    }

    /** Sends one consumer-control bit (volume, media, home, back…). */
    fun sendConsumerBit(position: Int) {
        when (_mode.value) {
            Mode.BLUETOOTH -> bluetooth.sendConsumerTap(position)
            Mode.WIFI -> viewModelScope.launch {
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
        when (_mode.value) {
            Mode.WIFI -> viewModelScope.launch { wifi.sendKeyCode(keyCode) }
            Mode.BLUETOOTH -> {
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
                _toast.value = "يتوفر تحديث جديد: ${info.version}"
            }
        }
    }

    fun downloadUpdate() {
        val info = _updateState.value.available ?: return
        // Gate on the "install unknown apps" permission BEFORE downloading —
        // otherwise the user downloads ~13 MB and only then gets thrown into
        // Settings, which read as "the update doesn't install".
        if (!updater.canInstall()) {
            _updateState.value = _updateState.value.copy(
                pendingInstall = true,
                downloadedUrl = null,
                error = "اسمح أولاً بتثبيت التطبيقات من هذا التطبيق " +
                    "(ستفتح الإعدادات الآن) ثم عد واضغط «تحديث الآن» مرة أخرى"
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
                    error = "فشل التحميل: ${e.message ?: "خطأ في الشبكة"}"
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
                error = "الملف المحمّل غير صالح — اضغط «تحديث الآن» لإعادة التحميل"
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
                error = "تعذّر فتح مثبّت النظام: ${e.message ?: "خطأ"} — " +
                    "جرّب زر «تنزيل من المتصفح»"
            )
        }
    }

    /**
     * Called from ON_RESUME: if an install was requested and everything is
     * ready (permission granted after the Settings detour, APK on disk),
     * continue the install without making the user tap again.
     */
    fun onAppResumed() {
        val state = _updateState.value
        val info = state.available ?: return
        if (!state.pendingInstall || state.downloading != null) return
        if (state.downloadedUrl != info.apkUrl) return
        if (!updater.canInstall()) return
        launchInstaller(info.apkUrl)
    }

    /** Fallback: open the release asset in the browser (own loader/installer). */
    fun openUpdateInBrowser() {
        val url = _updateState.value.available?.apkUrl ?: return
        try {
            updater.openInBrowser(url)
        } catch (e: Exception) {
            Log.w(TAG, "open browser failed", e)
            _updateState.value = _updateState.value.copy(
                error = "تعذّر فتح المتصفح للتنزيل اليدوي"
            )
        }
    }

    fun dismissUpdate() {
        _updateState.value = _updateState.value.copy(available = null)
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------
    override fun onCleared() {
        // Close Bluetooth sockets/proxies, TV sockets, NSD and the bridge.
        try {
            bluetooth.release()
        } catch (e: Exception) {
            Log.w(TAG, "bt release failed", e)
        }
        try {
            wifi.release()
        } catch (e: Exception) {
            Log.w(TAG, "wifi release failed", e)
        }
        super.onCleared()
    }
}
