package com.hidbridge.app.wifi

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.ArrayDeque

/** mDNS discovery of Android TV / Google TV remote services. */
class TvDiscovery(context: Context) {

    companion object {
        private const val TAG = "TvDiscovery"
        const val SERVICE_TYPE = "_androidtvremote2._tcp"
    }

    data class DiscoveredTv(val serviceName: String, val host: String, val port: Int)

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val handler = Handler(Looper.getMainLooper())

    private val _devices = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val devices: StateFlow<List<DiscoveredTv>> = _devices
    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering

    private var multicastLock: WifiManager.MulticastLock? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val queue = ArrayDeque<NsdServiceInfo>()
    private val pending = mutableSetOf<String>()
    private val retries = mutableMapOf<String, Int>()
    private var resolving = false
    private var generation = 0

    @Synchronized
    fun start() {
        stop()
        val token = ++generation
        _isDiscovering.value = true
        _devices.value = emptyList()
        try {
            multicastLock = wifiManager.createMulticastLock("hidbridge-mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) { Log.w(TAG, "multicast lock failed", e) }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) { Log.d(TAG, "discovery started") }
            override fun onServiceFound(service: NsdServiceInfo) {
                if (generation != token) return
                if (service.serviceType?.contains(SERVICE_TYPE.substringBefore("_tcp")) != true &&
                    service.serviceType?.contains(SERVICE_TYPE) != true) return
                synchronized(this@TvDiscovery) {
                    if (pending.add(service.serviceName)) queue.add(service)
                    resolveNext(token)
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                if (generation != token) return
                synchronized(this@TvDiscovery) {
                    pending.remove(service.serviceName)
                    queue.removeAll { it.serviceName == service.serviceName }
                    _devices.value = _devices.value.filterNot { it.serviceName == service.serviceName }
                }
            }
            override fun onDiscoveryStopped(serviceType: String?) {
                if (generation == token) _isDiscovering.value = false
            }
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                if (generation == token) _isDiscovering.value = false
                Log.w(TAG, "start failed code=$errorCode")
            }
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {
                Log.w(TAG, "stop failed code=$errorCode")
            }
        }
        discoveryListener = listener
        try { nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
        catch (e: Exception) { Log.e(TAG, "discoverServices failed", e); _isDiscovering.value = false }
    }

    /** Android allows only one resolve operation at a time; serialize and retry busy responses. */
    @Synchronized
    private fun resolveNext(token: Int) {
        if (generation != token || resolving) return
        val service = queue.poll() ?: return
        resolving = true
        try {
            nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) {
                    synchronized(this@TvDiscovery) {
                        if (generation != token) return
                        resolving = false
                        if (pending.remove(info.serviceName)) {
                            retries.remove(info.serviceName)
                            val host = info.host?.hostAddress
                            if (host != null) {
                                val tv = DiscoveredTv(info.serviceName, host, info.port)
                                if (_devices.value.none { it.host == tv.host && it.port == tv.port }) _devices.value = _devices.value + tv
                            }
                        }
                        resolveNext(token)
                    }
                }
                override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) {
                    synchronized(this@TvDiscovery) {
                        if (generation != token) return
                        resolving = false
                        val count = retries[service.serviceName] ?: 0
                        val max = if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE) 4 else 2
                        if (count < max && pending.contains(service.serviceName)) {
                            retries[service.serviceName] = count + 1
                            handler.postDelayed({
                                synchronized(this@TvDiscovery) {
                                    if (generation == token && pending.contains(service.serviceName)) {
                                        queue.add(service)
                                        resolveNext(token)
                                    }
                                }
                            }, 450L * (count + 1))
                        } else {
                            pending.remove(service.serviceName)
                            retries.remove(service.serviceName)
                        }
                        resolveNext(token)
                    }
                    Log.w(TAG, "resolve failed: ${service.serviceName} code=$errorCode")
                }
            })
        } catch (e: Exception) {
            resolving = false
            pending.remove(service.serviceName)
            Log.w(TAG, "resolveService failed", e)
            resolveNext(token)
        }
    }

    @Synchronized
    fun stop() {
        generation++
        discoveryListener?.let { try { nsdManager.stopServiceDiscovery(it) } catch (_: Exception) { } }
        discoveryListener = null
        queue.clear()
        pending.clear()
        retries.clear()
        resolving = false
        _isDiscovering.value = false
        multicastLock?.let { try { if (it.isHeld) it.release() } catch (_: Exception) { } }
        multicastLock = null
    }

    fun portsFor(advertisedPort: Int): Pair<Int, Int> = when {
        advertisedPort == AndroidTvRemoteClient.DEFAULT_PAIR_PORT -> AndroidTvRemoteClient.DEFAULT_PAIR_PORT to AndroidTvRemoteClient.DEFAULT_COMMAND_PORT
        advertisedPort in 1..65534 -> (advertisedPort + 1) to advertisedPort
        else -> AndroidTvRemoteClient.DEFAULT_PAIR_PORT to AndroidTvRemoteClient.DEFAULT_COMMAND_PORT
    }
}
