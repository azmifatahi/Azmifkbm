package com.hidbridge.app.wifi

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * mDNS discovery of Android TV / Google TV remote services
 * (`_androidtvremote2._tcp`) via [NsdManager].
 *
 * A multicast lock is held while browsing — without it many phones silently
 * drop multicast DNS answers and the TV never appears.
 */
class TvDiscovery(context: Context) {

    companion object {
        private const val TAG = "TvDiscovery"
        const val SERVICE_TYPE = "_androidtvremote2._tcp"
    }

    data class DiscoveredTv(
        val serviceName: String,
        val host: String,
        val port: Int
    )

    private val nsdManager: NsdManager =
        context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager: WifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val _devices = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val devices: StateFlow<List<DiscoveredTv>> = _devices

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering

    private var multicastLock: WifiManager.MulticastLock? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolving = mutableSetOf<String>()

    /** Starts browsing. Safe to call repeatedly (restarts). */
    @Synchronized
    fun start() {
        stop()
        _isDiscovering.value = true
        _devices.value = emptyList()

        try {
            multicastLock = wifiManager.createMulticastLock("hidbridge-mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "multicast lock failed", e)
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) {
                Log.d(TAG, "discovery started")
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType?.contains(SERVICE_TYPE.substringBefore("_tcp")) != true &&
                    service.serviceType?.contains(SERVICE_TYPE) != true
                ) return
                synchronized(this@TvDiscovery) {
                    if (resolving.contains(service.serviceName)) return
                    resolving.add(service.serviceName)
                }
                try {
                    nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            synchronized(this@TvDiscovery) {
                                resolving.remove(info.serviceName)
                            }
                            val host = info.host?.hostAddress ?: return
                            val port = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                info.port
                            } else {
                                @Suppress("DEPRECATION") info.port
                            }
                            val tv = DiscoveredTv(info.serviceName, host, port)
                            val list = _devices.value
                            if (list.none { it.host == tv.host && it.port == tv.port }) {
                                _devices.value = list + tv
                                Log.d(TAG, "found ${tv.serviceName} @ $host:$port")
                            }
                        }

                        override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) {
                            synchronized(this@TvDiscovery) {
                                resolving.remove(service.serviceName)
                            }
                            Log.w(TAG, "resolve failed: ${service.serviceName} code=$errorCode")
                        }
                    })
                } catch (e: Exception) {
                    Log.w(TAG, "resolveService failed", e)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                synchronized(this@TvDiscovery) {
                    resolving.remove(service.serviceName)
                }
                _devices.value = _devices.value.filterNot { it.serviceName == service.serviceName }
            }

            override fun onDiscoveryStopped(serviceType: String?) {
                _isDiscovering.value = false
            }

            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                Log.w(TAG, "start failed code=$errorCode")
                _isDiscovering.value = false
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {
                Log.w(TAG, "stop failed code=$errorCode")
            }
        }
        discoveryListener = listener
        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.e(TAG, "discoverServices failed", e)
            _isDiscovering.value = false
        }
    }

    @Synchronized
    fun stop() {
        discoveryListener?.let {
            try {
                nsdManager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
        resolving.clear()
        _isDiscovering.value = false
        multicastLock?.let {
            try {
                if (it.isHeld) it.release()
            } catch (_: Exception) {
            }
        }
        multicastLock = null
    }

    /**
     * Derives the pairing port from the advertised command port.
     * Google's service advertises the control port (6466) and pairs on the
     * next port (6467). Some builds advertise 6467 directly.
     */
    fun portsFor(advertisedPort: Int): Pair<Int, Int> =
        if (advertisedPort == AndroidTvRemoteClient.DEFAULT_PAIR_PORT) {
            AndroidTvRemoteClient.DEFAULT_PAIR_PORT to AndroidTvRemoteClient.DEFAULT_COMMAND_PORT
        } else {
            (advertisedPort + 1) to advertisedPort
        }
}
