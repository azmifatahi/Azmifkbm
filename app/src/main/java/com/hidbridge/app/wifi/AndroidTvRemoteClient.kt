package com.hidbridge.app.wifi

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import com.hidbridge.app.R

/**
 * Client for Google's **Android TV Remote Service (protocol v2)** — the same
 * protocol the official Google Home / Google TV phone apps use. Nothing is
 * installed on the TV: every Android TV / Google TV ships the service.
 *
 *  - **Discovery** is done by [TvDiscovery] (`_androidtvremote2._tcp` mDNS).
 *  - **Pairing** (TLS :6467) runs the POLO handshake: the TV shows a 6-char
 *    hex code; we prove we can see it by sending
 *    `SHA-256(clientN ‖ clientE ‖ serverN ‖ serverE ‖ code[2:])` — the first
 *    digest byte must equal `code[0..2]` (typo check, local).
 *  - **Control** (TLS :6466) exchanges varint-framed protobuf `RemoteMessage`s:
 *    configure / set-active handshake, ping keep-alive, `RemoteKeyInject`
 *    with Android keycodes, and IME batch edits for fast text input.
 *
 * Verified byte-level against `tronikos/androidtvremote2` (the library used
 * by Home Assistant) — see README for references.
 */
class AndroidTvRemoteClient(
    private val context: Context,
    private val clientName: String = "HidBridge"
) {
    companion object {
        private const val TAG = "AtvRemote"
        const val DEFAULT_COMMAND_PORT = 6466
        const val DEFAULT_PAIR_PORT = 6467

        /** Feature bits from remotemessage.proto (Feature flags). */
        const val FEATURE_PING = 1
        const val FEATURE_KEY = 2
        const val FEATURE_IME = 4
        const val FEATURE_VOICE = 8
        const val FEATURE_POWER = 32
        const val FEATURE_VOLUME = 64
        const val FEATURE_APP_LINK = 512

        /** What we advertise back: ping, keys, IME, power, volume and app links. */
        private const val OUR_FEATURES =
            FEATURE_PING or FEATURE_KEY or FEATURE_IME or FEATURE_POWER or FEATURE_VOLUME or FEATURE_APP_LINK

        private const val PAIRING_TIMEOUT_MS = 15_000L
        private const val READ_TIMEOUT_MS = 15_000L
        private const val CONTROL_IDLE_TIMEOUT_MS = 35_000

        fun sha256Hex(data: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(data)
                .joinToString("") { "%02x".format(it) }
    }

    // -----------------------------------------------------------------
    // Android keycodes (frameworks/native include/android/keycodes.h)
    // -----------------------------------------------------------------
    object Key {
        const val HOME = 3
        const val BACK = 4
        const val DPAD_UP = 19
        const val DPAD_DOWN = 20
        const val DPAD_LEFT = 21
        const val DPAD_RIGHT = 22
        const val DPAD_CENTER = 23
        const val VOLUME_UP = 24
        const val VOLUME_DOWN = 25
        const val POWER = 26
        const val MENU = 82
        const val MEDIA_PLAY_PAUSE = 85
        const val MEDIA_STOP = 86
        const val MEDIA_NEXT = 87
        const val MEDIA_PREVIOUS = 88
        const val MEDIA_REWIND = 89
        const val MEDIA_FAST_FORWARD = 90
        const val ENTER = 66
        const val DEL = 67
        const val MUTE = 164
        const val INFO = 165
        const val CHANNEL_UP = 166
        const val CHANNEL_DOWN = 167
        const val TV = 170
        const val GUIDE = 172
        const val CAPTIONS = 175
        const val TV_INPUT = 178
        const val SETTINGS = 176
        const val SEARCH = 84
        const val BRIGHTNESS_UP = 221
        const val BRIGHTNESS_DOWN = 220
        const val MEDIA_PLAY = 126
        const val MEDIA_PAUSE = 127
        const val MEDIA_RECORD = 130

        /** RemoteKeyInject direction: SHORT = normal tap. */
        const val DIR_SHORT = 3
    }

    // -----------------------------------------------------------------
    // State
    // -----------------------------------------------------------------

    enum class SessionState { IDLE, PAIRING, WAITING_CODE, CONNECTING, READY, DISCONNECTED, ERROR }

    private val _state = MutableStateFlow(SessionState.IDLE)
    val state: StateFlow<SessionState> = _state

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    data class VolumeState(val level: Int, val max: Int, val muted: Boolean)

    private val _volume = MutableStateFlow<VolumeState?>(null)
    val volume: StateFlow<VolumeState?> = _volume

    private val _isOn = MutableStateFlow<Boolean?>(null)
    val isOn: StateFlow<Boolean?> = _isOn

    /**
     * True once the TV reached the on-screen-code stage in the current
     * [pair] attempt. Port-fallback loops use this to stop retrying other
     * ports after the handshake actually worked (a wrong code must not be
     * followed by a second pairing prompt on another port).
     */
    @Volatile
    var reachedCodePrompt: Boolean = false
        private set

    @Volatile private var certFailure = false

    /**
     * True (once) when the last [connectRemote] failure was a certificate /
     * TLS-pin problem — the only failure the caller can self-heal by
     * forgetting the pin and re-pairing.
     */
    fun consumeCertificateFailure(): Boolean {
        val r = certFailure
        certFailure = false
        return r
    }

    private fun isCertFailure(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is java.security.cert.CertificateException) return true
            val msg = t.message ?: ""
            if (t is javax.net.ssl.SSLHandshakeException &&
                (msg.contains("certificate", ignoreCase = true) || msg.contains("re-pair", ignoreCase = true))
            ) return true
            t = t.cause
        }
        return false
    }

    private val _currentApp = MutableStateFlow("")
    val currentApp: StateFlow<String> = _currentApp

    // -----------------------------------------------------------------
    // Internals
    // -----------------------------------------------------------------

    private val identity: TvIdentity = TvIdentity.loadOrCreate(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var readerJob: kotlinx.coroutines.Job? = null
    @Volatile private var pinDeferred: kotlinx.coroutines.CompletableDeferred<String>? = null

    /**
     * Single consumer guarantees every frame hits the wire in order —
     * concurrent writers on the same OutputStream can interleave bytes and
     * corrupt the protobuf framing.
     */
    private val writeQueue = kotlinx.coroutines.channels.Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (task in writeQueue) {
                try {
                    task()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w(TAG, "write failed: ${e.message}")
                }
            }
        }
    }

    @Volatile private var imeCounter = 0
    @Volatile private var imeFieldCounter = 0

    /** host → SHA-256 fingerprint of the TV certificate seen at pairing. */
    private val pinned: MutableMap<String, String> = ConcurrentHashMap()

    private val prefs = context.getSharedPreferences("tv_pairings", Context.MODE_PRIVATE)
    init {
        prefs.all.forEach { (k, v) -> if (v is String) pinned[k] = v }
    }

    /** True when [host] has already been paired from this install. */
    fun isPaired(host: String): Boolean = pinned.containsKey(host)

    /** Supplies the on-screen code while [pair] is suspended at WAITING_CODE. */
    fun submitPairingCode(code: String) {
        pinDeferred?.complete(code.trim())
    }

    fun cancelPairing() {
        pinDeferred?.complete("")
        close()
    }

    // -----------------------------------------------------------------
    // TLS plumbing
    // -----------------------------------------------------------------

    private fun keyManagers(): Array<javax.net.ssl.KeyManager> {
        val ks = java.security.KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("tv", identity.signingKey, "hidbridge".toCharArray(), arrayOf(identity.x509))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, "hidbridge".toCharArray())
        return kmf.keyManagers
    }

    private fun trustManagers(pinFingerprint: String?): Array<TrustManager> {
        val fallback = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        if (pinFingerprint == null) return arrayOf(fallback)
        val expected = pinFingerprint
        return arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw java.security.cert.CertificateException("no server certificate")
                val actual = sha256Hex(leaf.encoded)
                if (!actual.equals(expected, ignoreCase = true)) {
                    throw java.security.cert.CertificateException(
                        "TV certificate changed (was paired, now $actual) — re-pair required"
                    )
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })
    }

    private fun tlsConnect(host: String, port: Int, pinFingerprint: String?): SSLSocket {
        val ctx = SSLContext.getInstance("TLS").apply {
            init(keyManagers(), trustManagers(pinFingerprint), SecureRandom())
        }
        val raw = Socket()
        var ssl: SSLSocket? = null
        try {
            raw.connect(InetSocketAddress(host, port), 8_000)
            raw.tcpNoDelay = true
            raw.keepAlive = true
            ssl = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            ssl.useClientMode = true
            ssl.soTimeout = 10_000
            ssl.startHandshake()
            return ssl
        } catch (e: Exception) {
            try { ssl?.close() } catch (_: Exception) { }
            try { raw.close() } catch (_: Exception) { }
            throw e
        }
    }

    private fun peerFingerprint(ssl: SSLSocket): String? = try {
        val cert = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
        cert?.let { sha256Hex(it.encoded) }
    } catch (e: Exception) {
        Log.w(TAG, "peer fingerprint failed", e)
        null
    }

    // -----------------------------------------------------------------
    // Pairing (POLO, port 6467)
    // -----------------------------------------------------------------

    /**
     * Runs the full POLO pairing handshake. Suspends at [SessionState.WAITING_CODE]
     * until the user submits the 6-hex code shown on the TV via [submitPairingCode].
     *
     * @return true when the TV stored our certificate.
     */
    suspend fun pair(host: String, pairPort: Int = DEFAULT_PAIR_PORT): Boolean {
        close()
        _state.value = SessionState.PAIRING
        _status.value = context.getString(R.string.wc_02)
        reachedCodePrompt = false

        var ssl: SSLSocket? = null
        return try {
            ssl = withTimeout(20_000) { tlsConnect(host, pairPort, pinFingerprint = null) }
            socket = ssl
            ssl.soTimeout = READ_TIMEOUT_MS.toInt() // bound every blocking read
            val out = ssl.outputStream
            val input = ssl.inputStream
            // Deferred is created BEFORE the code prompt so submitPairingCode()
            // can never race with a still-null deferred.
            pinDeferred = kotlinx.coroutines.CompletableDeferred()

            // 1 → PairingRequest (service_name = "atvremote", per protocol convention)
            writeMessage(
                out,
                ProtoWriter()
                    .varint(1, 2)          // protocol_version = 2
                    .varint(2, 200)        // status = STATUS_OK
                    .message(10) {         // pairing_request
                        string(1, "atvremote")
                        string(2, clientName)
                    }
            )

            // Handshake loop: answer each step, then wait for the on-screen code.
            var awaitingCode = false
            while (true) {
                val raw = withTimeout(READ_TIMEOUT_MS) { readMessage(input) } ?: break
                val fields = parseProto(raw)
                val status = fields.filterIsInstance<ProtoField.Varint>()
                    .firstOrNull { it.field == 2 }?.value ?: 200L
                if (status != 200L) {
                    throw IllegalStateException("TV rejected pairing (status=$status)")
                }

                when {
                    fields.any { it is ProtoField.Len && it.field == 11 } -> {
                        // pairing_request_ack → offer Options (hex, 6 symbols, input role)
                        writeMessage(
                            out,
                            ProtoWriter()
                                .varint(1, 2).varint(2, 200)
                                .message(20) {           // options
                                    message(1) {          // input_encodings[0]
                                        varint(1, 3)      // ENCODING_TYPE_HEXADECIMAL
                                        varint(2, 6)      // symbol_length
                                    }
                                    varint(3, 1)          // preferred_role = ROLE_TYPE_INPUT
                                }
                        )
                    }
                    fields.any { it is ProtoField.Len && it.field == 20 } -> {
                        // options → confirm Configuration
                        writeMessage(
                            out,
                            ProtoWriter()
                                .varint(1, 2).varint(2, 200)
                                .message(30) {           // configuration
                                    message(1) {          // encoding
                                        varint(1, 3)      // hex
                                        varint(2, 6)      // 6 symbols
                                    }
                                    varint(2, 1)          // client_role = INPUT
                                }
                        )
                    }
                    fields.any { it is ProtoField.Len && it.field == 31 } -> {
                        // configuration_ack → the TV is now showing the code
                        awaitingCode = true
                        reachedCodePrompt = true
                        _state.value = SessionState.WAITING_CODE
                        _status.value = context.getString(R.string.wc_03)
                        break
                    }
                    else -> Log.w(TAG, "unexpected pairing step: fields=${fields.map { it.field }}")
                }
            }
            if (!awaitingCode) throw IllegalStateException("handshake ended before code display")

            // 2 → wait for the user to type the code, then prove we saw it
            val code = withTimeout(120_000) { pinDeferred!!.await() }
            if (code.length != 6 || code.any { it !in "0123456789abcdefABCDEF" }) {
                _state.value = SessionState.ERROR
                _status.value = context.getString(R.string.wc_04)
                closeSocketOnly()
                return false
            }

            val serverCert = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
                ?: throw IllegalStateException("no TV certificate")
            val secret = computePairingSecret(identity, serverCert, code)

            writeMessage(
                out,
                ProtoWriter()
                    .varint(1, 2).varint(2, 200)
                    .message(40) { bytes(1, secret) }   // secret
            )

            val raw = withTimeout(READ_TIMEOUT_MS) { readMessage(input) }
                ?: throw IllegalStateException("connection closed before secret_ack")
            val fields = parseProto(raw)
            val status = fields.filterIsInstance<ProtoField.Varint>()
                .firstOrNull { it.field == 2 }?.value ?: 200L
            if (status != 200L) throw IllegalStateException("secret rejected (status=$status)")
            if (fields.none { it is ProtoField.Len && it.field == 41 }) {
                throw IllegalStateException("missing secret_ack")
            }

            // Success — pin the TV certificate for all future connections.
            peerFingerprint(ssl)?.let { fp ->
                pinned[host] = fp
                prefs.edit().putString(host, fp).apply()
            }
            reachedCodePrompt = false // pairing finished — a later control
            // failure must not look like "waiting for the user".
            _state.value = SessionState.IDLE
            _status.value = context.getString(R.string.wc_05)
            Log.i(TAG, "paired with $host")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "pairing failed", e)
            _state.value = SessionState.ERROR
            _status.value = context.getString(
                R.string.wc_06,
                e.message ?: context.getString(R.string.wc_unk)
            )
            false
        } finally {
            pinDeferred = null
            if (ssl != null && socket === ssl) closeSocketOnly() else try { ssl?.close() } catch (_: Exception) {}
        }
    }

    /**
     * SHA-256(clientN ‖ clientE ‖ serverN ‖ serverE ‖ code[2:]) with every
     * integer encoded as minimal big-endian bytes (leading zeros stripped) —
     * identical to the reference implementation (pairing.py).
     * Also validates digest[0] == code[0..2] locally so typos are caught
     * without wasting a round trip.
     */
    private fun computePairingSecret(
        ident: TvIdentity,
        serverCert: X509Certificate,
        code: String
    ): ByteArray {
        val serverKey = serverCert.publicKey as java.security.interfaces.RSAPublicKey
        val md = MessageDigest.getInstance("SHA-256")
        md.update(ident.intToBytes(ident.publicKey.modulus))
        md.update(ident.intToBytes(ident.publicKey.publicExponent))
        md.update(ident.intToBytes(serverKey.modulus))
        md.update(ident.intToBytes(serverKey.publicExponent))
        val nonce = code.substring(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        md.update(nonce)
        val digest = md.digest()

        val expected = code.substring(0, 2).toInt(16)
        if ((digest[0].toInt() and 0xFF) != expected) {
            throw IllegalArgumentException(context.getString(R.string.wc_07))
        }
        return digest
    }

    // -----------------------------------------------------------------
    // Control session (port 6466)
    // -----------------------------------------------------------------

    /**
     * Opens the long-lived control connection. The reader coroutine answers
     * pings and completes the configure/set-active handshake automatically.
     */
    suspend fun connectRemote(host: String, commandPort: Int = DEFAULT_COMMAND_PORT): Boolean {
        close()
        certFailure = false
        _state.value = SessionState.CONNECTING
        _status.value = context.getString(R.string.wc_08)
        var ssl: SSLSocket? = null
        return try {
            val fp = pinned[host]
            ssl = withTimeout(10_000) { tlsConnect(host, commandPort, fp) }
            val connected = ssl!!
            socket = connected
            connected.soTimeout = CONTROL_IDLE_TIMEOUT_MS
            output = connected.outputStream
            imeCounter = 0
            imeFieldCounter = 0
            _state.value = SessionState.READY
            _status.value = context.getString(R.string.wc_09)
            startReader(connected)
            true
        } catch (e: CancellationException) {
            if (ssl != null && socket === ssl) closeSocketOnly()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "connectRemote failed", e)
            certFailure = isCertFailure(e)
            _state.value = SessionState.ERROR
            _status.value = context.getString(R.string.wc_10, e.message)
            false
        }
    }

    private fun startReader(ssl: SSLSocket) {
        val input = ssl.inputStream
        readerJob = scope.launch {
            try {
                while (true) {
                    val raw = readMessage(input) ?: break
                    handleRemoteMessage(raw)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "reader ended: ${e.message}")
            } finally {
                // An old reader can finish after a reconnect. It must never
                // close or mark disconnected the new socket.
                if (socket === ssl) {
                    closeSocketOnly()
                    _state.value = SessionState.DISCONNECTED
                    _status.value = context.getString(R.string.wc_01)
                }
            }
        }
    }

    private suspend fun handleRemoteMessage(raw: ByteArray) {
        val fields = try {
            parseProto(raw)
        } catch (e: Exception) {
            Log.w(TAG, "bad message: ${e.message}")
            return
        }
        for (f in fields) {
            if (f !is ProtoField.Len) continue
            when (f.field) {
                1 -> { // remote_configure — announce our feature mask
                    val supported = varintOf(f.data, 1)?.toInt() ?: 0
                    val negotiated = OUR_FEATURES and supported
                    reply(
                        ProtoWriter().message(1) {
                            varint(1, negotiated)
                            message(2) {
                                varint(3, 1)
                                string(4, "1")
                                string(5, "atvremote")
                                string(6, "1.0.0")
                            }
                        }
                    )
                }
                2 -> { // remote_set_active
                    reply(ProtoWriter().message(2) { varint(1, OUR_FEATURES) })
                }
                8 -> { // remote_ping_request → echo val1
                    val val1 = varintOf(f.data, 1) ?: 0L
                    reply(ProtoWriter().message(9) { varint(1, val1) })
                }
                20 -> { // remote_ime_key_inject — remember counters
                    nested(f.data, 1)?.let { appInfo ->
                        varintOf(appInfo, 1)?.let { imeCounter = it.toInt() }
                    }
                    nested(f.data, 2)?.let { status ->
                        varintOf(status, 1)?.let { imeFieldCounter = it.toInt() }
                    }
                }
                22 -> { // remote_ime_show_request
                    nested(f.data, 2)?.let { status ->
                        varintOf(status, 1)?.let { imeFieldCounter = it.toInt() }
                    }
                }
                40 -> { // remote_start
                    _isOn.value = varintOf(f.data, 1)?.let { it != 0L } ?: true
                }
                50 -> { // remote_set_volume_level
                    _volume.value = VolumeState(
                        level = (varintOf(f.data, 7) ?: 0L).toInt(),
                        max = (varintOf(f.data, 6) ?: 0L).toInt(),
                        muted = (varintOf(f.data, 8) ?: 0L) != 0L
                    )
                }
            }
        }
    }

    /** Fire-and-forget key tap (always written off the main thread, in order). */
    fun sendKey(keyCode: Int) {
        val out = output ?: return
        enqueue(out) {
            writeMessage(
                out,
                ProtoWriter().message(10) {   // remote_key_inject
                    varint(1, keyCode)
                    varint(2, Key.DIR_SHORT)
                }
            )
        }
    }

    /** Sends a full text string through the TV's IME (fast, no per-char delay). */
    fun sendText(text: String) {
        if (text.isEmpty()) return
        val out = output ?: return
        enqueue(out) {
            writeMessage(
                out,
                ProtoWriter().message(21) {          // remote_ime_batch_edit
                    varint(1, imeCounter)
                    varint(2, imeFieldCounter)
                    message(3) {                      // edit_info
                        varint(1, 1)                  // insert = true
                        message(2) {                  // text_field_status (RemoteImeObject)
                            varint(1, text.length)
                            varint(2, text.length)
                            string(3, text)
                        }
                    }
                }
            )
        }
    }

    private fun reply(message: ProtoWriter) {
        val out = output ?: return
        enqueue(out) { writeMessage(out, message) }
    }

    private fun enqueue(out: OutputStream, write: () -> Unit) {
        writeQueue.trySend {
            if (output !== out) return@trySend
            try { write() } catch (e: java.io.IOException) {
                wireFailed(out)
                throw e
            }
        }
    }

    private fun wireFailed(out: OutputStream) {
        if (output !== out) return
        closeSocketOnly()
        readerJob?.cancel()
        readerJob = null
        _state.value = SessionState.DISCONNECTED
        _status.value = context.getString(R.string.wc_01)
    }

    private fun writeMessage(out: OutputStream, writer: ProtoWriter) {
        writeFramed(out, writer.toByteArray())
    }

    private fun readMessage(input: InputStream): ByteArray? = readFramed(input)

    private fun varintOf(data: ByteArray, field: Int): Long? =
        parseProto(data).filterIsInstance<ProtoField.Varint>().firstOrNull { it.field == field }?.value

    private fun nested(data: ByteArray, field: Int): ByteArray? =
        parseProto(data).filterIsInstance<ProtoField.Len>().firstOrNull { it.field == field }?.data

    // -----------------------------------------------------------------
    // Teardown
    // -----------------------------------------------------------------

    private fun closeSocketOnly() {
        val old = socket
        socket = null
        output = null
        try { old?.close() } catch (_: Exception) {}
    }

    fun close() {
        val reader = readerJob
        readerJob = null
        closeSocketOnly()
        reader?.cancel()
        _state.value = SessionState.IDLE
    }

    /** Full teardown — call from onCleared()/onDestroy(). */
    fun release() {
        close()
        scope.cancel()
        writeQueue.close()
    }

    /** Forgets the pinned certificate for [host] (forces re-pairing). */
    fun forget(host: String) {
        pinned.remove(host)
        prefs.edit().remove(host).apply()
    }
}
