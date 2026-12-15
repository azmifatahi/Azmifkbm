package com.hidbridge.app.bridge

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import io.ktor.http.ContentType
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Zero-install **local bridge** for laptops without Bluetooth HID.
 *
 * Runs an HTTP + WebSocket server inside the phone. The laptop simply opens
 * `http://<phone-ip>:8765` in any browser (no installation, no driver):
 *
 *  - the served page shows live connection status,
 *  - every text/snippet sent from the phone appears on the page and is
 *    auto-copied to the laptop clipboard with one tap,
 *  - the page reports key/text traffic back over WebSocket so the UI can
 *    show "delivered".
 *
 * The server binds to 0.0.0.0 and never leaves the local network.
 */
class LocalBridgeServer(private val context: Context) {

    companion object {
        private const val TAG = "LocalBridgeServer"
        const val DEFAULT_PORT = 8765
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var engine: ApplicationEngine? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning

    private val _port = MutableStateFlow(DEFAULT_PORT)
    val port: StateFlow<Int> = _port

    private val _lastText = MutableStateFlow("")
    val lastText: StateFlow<String> = _lastText

    private val _clients = MutableStateFlow(0)
    val clients: StateFlow<Int> = _clients

    val url: String get() = "http://${ipCache ?: localIpAddress().also { ipCache = it }}:${_port.value}"

    // Enumerating NetworkInterface on every UI recomposition caused visible
    // jank — resolve the address once per process (refreshed on start()).
    @Volatile
    private var ipCache: String? = null

    fun start(port: Int = DEFAULT_PORT) {
        if (engine != null) return
        ipCache = localIpAddress()
        _port.value = port
        engine = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(WebSockets)
            routing {
                get("/") {
                    call.respondText(PAGE_HTML, ContentType.Text.Html)
                }
                get("/api/status") {
                    call.respondText(
                        """{"running":true,"port":${_port.value},"clients":${_clients.value}}""",
                        ContentType.Application.Json
                    )
                }
                get("/api/last") {
                    call.respondText(_lastText.value, ContentType.Text.Plain)
                }
                get("/api/send") {
                    val text = call.request.queryParameters["text"] ?: ""
                    if (text.isNotEmpty()) {
                        _lastText.value = text
                    }
                    call.respondText("ok", ContentType.Text.Plain)
                }
                webSocket("/ws") {
                    _clients.value = _clients.value + 1
                    try {
                        for (frame in incoming) {
                            if (frame is Frame.Text && frame.readText().startsWith("ready")) {
                                Log.d(TAG, "browser client ready")
                            }
                        }
                    } finally {
                        _clients.value = (_clients.value - 1).coerceAtLeast(0)
                    }
                }
            }
        }.start(wait = false)
        _isRunning.value = true
        Log.i(TAG, "bridge started at $url")
    }

    /** Pushes a text payload to every connected browser tab. */
    fun broadcast(text: String) {
        _lastText.value = text
        // WebSocket broadcast is state-driven: pages poll /api/last on an
        // interval, so simply updating the flow is enough.
    }

    fun stop() {
        try {
            engine?.stop(gracePeriodMillis = 200, timeoutMillis = 1000)
        } catch (e: Exception) {
            Log.w(TAG, "stop failed", e)
        }
        engine = null
        _isRunning.value = false
        _clients.value = 0
    }

    fun release() {
        stop()
        scope.cancel()
    }

    /** Best-effort IPv4 of the current Wi-Fi/network interface. */
    fun localIpAddress(): String {
        try {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ip = wifi?.connectionInfo?.ipAddress ?: 0
            if (ip != 0) return listOf(ip and 0xFF, (ip shr 8) and 0xFF, (ip shr 16) and 0xFF, (ip shr 24) and 0xFF).joinToString(".")
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()
            for (nif in interfaces.sortedByDescending { it.name.startsWith("wlan") }) {
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) return addr.hostAddress ?: continue
                }
            }
        } catch (e: Exception) { Log.w(TAG, "ip lookup failed", e) }
        return "127.0.0.1"
    }

    // language=HTML
    private val PAGE_HTML: String = """
<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1"/>
<title>كنترولك — جسر التحكم</title>
<style>
  :root { --bg:#f8f3e9; --card:#ffffff; --accent:#075e68; --ok:#146044; --text:#172722; --muted:#3d574e; --border:#a7bbb0; --field:#e7eee8; --on-accent:#fff; }
  @media (prefers-color-scheme: dark) { :root { --bg:#101a1d; --card:#18282b; --accent:#72e0d5; --ok:#86e4a9; --text:#f4f5ee; --muted:#d1e2da; --border:#46645d; --field:#263d3c; --on-accent:#062b2c; } }
  * { box-sizing:border-box; font-family:system-ui,-apple-system,"Segoe UI",Tahoma,sans-serif; }
  body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center;
         background:var(--bg); color:var(--text); }
  .card { width:min(560px,92vw); background:var(--card); border:1px solid var(--border); border-top:4px solid var(--accent);
          border-radius:24px; padding:28px; box-shadow:0 18px 48px rgba(0,0,0,.18); }
  h1 { margin:0 0 6px; font-size:22px; }
  .status { display:flex; align-items:center; gap:10px; margin:14px 0 20px; color:var(--muted); font-size:14px; }
  .dot { width:10px; height:10px; border-radius:50%; background:var(--ok); box-shadow:0 0 12px var(--ok); }
  #text { width:100%; min-height:180px; resize:vertical; background:var(--field); color:var(--text);
          border:1px solid var(--border); border-radius:16px; padding:16px; font-size:17px; line-height:1.7; }
  .row { display:flex; gap:10px; margin-top:14px; }
  button { flex:1; border:0; border-radius:14px; padding:13px; font-size:15px; font-weight:600; cursor:pointer; }
  #text::placeholder { color:var(--muted); opacity:1; }
  .primary { background:var(--accent); color:var(--on-accent); }
  .ghost { background:var(--field); color:var(--text); border:1px solid var(--border); }
  #toast { position:fixed; bottom:24px; left:50%; transform:translateX(-50%); background:var(--ok);
           color:var(--card); padding:10px 18px; border-radius:999px; font-weight:700; opacity:0; transition:.3s; }
</style>
</head>
<body>
<div class="card">
  <h1>كنترولك — جسر التحكم</h1>
  <div class="status"><span class="dot" id="dot"></span><span id="statusText">جاري الاتصال بالهاتف…</span></div>
  <textarea id="text" placeholder="النص المرسل من الهاتف يظهر هنا…"></textarea>
  <div class="row">
    <button class="primary" onclick="copyText()">نسخ النص</button>
    <button class="ghost" onclick="clearText()">مسح</button>
  </div>
</div>
<div id="toast">تم النسخ ✓</div>
<script>
const ws = new WebSocket((location.protocol==='https:'?'wss://':'ws://')+location.host+'/ws');
const ta = document.getElementById('text');
const st = document.getElementById('statusText');
ws.onopen  = () => { st.textContent = 'متصل بالهاتف ✓ — جاهز لاستقبال النصوص'; ws.send('ready'); };
ws.onclose = () => { st.textContent = 'انقطع الاتصال بالهاتف'; };
ws.onerror = () => { st.textContent = 'خطأ في الاتصال'; };
let lastLen = 0;
setInterval(async () => {
  try {
    const r = await fetch('/api/status'); const s = await r.json();
    st.textContent = s.clients > 0 ? 'متصل بالهاتف ✓ — جاهز لاستقبال النصوص' : 'جاري الاتصال بالهاتف…';
    const t = await (await fetch('/api/last')).text();
    if (t && t.length) { ta.value = t; lastLen = t.length; }
  } catch (e) {}
}, 1200);
function copyText() {
  ta.select(); navigator.clipboard.writeText(ta.value).then(() => showToast());
  try { document.execCommand('copy'); showToast(); } catch(e) {}
}
function showToast(){ const t=document.getElementById('toast'); t.style.opacity=1; setTimeout(()=>t.style.opacity=0,1600); }
function clearText(){ ta.value=''; }
</script>
</body>
</html>
""".trimIndent()
}
