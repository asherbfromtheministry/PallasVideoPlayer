package com.vizvag.shieldvideo.playback.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.util.ArrayDeque

class RemoteDeviceDiscovery(context: Context) {
    private val appContext = context.applicationContext
    private val nsdManager =
        appContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    private val _devices = MutableStateFlow<List<RemoteDevice>>(emptyList())
    val devices: StateFlow<List<RemoteDevice>> = _devices.asStateFlow()

    @Volatile
    private var discovering = false
    private var multicastLock: WifiManager.MulticastLock? = null

    private val resolveLock = Any()
    private val pendingResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            discovering = true
            Log.i(TAG, "NSD discovery started")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            discovering = false
            Log.i(TAG, "NSD discovery stopped")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            enqueueResolve(serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            val id = serviceInfo.attributes["id"]?.toString(Charsets.UTF_8)
                ?.takeIf { it.isNotBlank() }
                ?: serviceInfo.serviceName.trim().lowercase()
            _devices.update { list ->
                list.filterNot {
                    it.deviceId.equals(id, true) ||
                        it.deviceId.equals(serviceInfo.serviceName.trim(), true)
                }
            }
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            discovering = false
            Log.w(TAG, "Start discovery failed: $errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "Stop discovery failed: $errorCode")
        }
    }

    fun start() {
        acquireMulticastLock()
        if (discovering) return
        runCatching {
            nsdManager.discoverServices(
                RemoteControlHttpServer.SERVICE_TYPE,
                NsdManager.PROTOCOL_DNS_SD,
                discoveryListener,
            )
        }.onFailure {
            discovering = false
            Log.w(TAG, "discoverServices: ${it.message}")
        }
    }

    fun stop() {
        runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
        discovering = false
        synchronized(resolveLock) {
            pendingResolve.clear()
            resolving = false
        }
        releaseMulticastLock()
    }

    /** Drop cached mDNS rows — UI must re-verify over HTTP. */
    fun clear() {
        _devices.value = emptyList()
    }

    fun addManual(host: String, port: Int, deviceId: String) {
        val h = host.trim()
        val id = deviceId.trim().lowercase().ifBlank { h }
        if (h.isBlank() || port <= 0) return
        val device = RemoteDevice(deviceId = id, host = h, port = port)
        _devices.update { list ->
            (list.filterNot { it.deviceId.equals(id, true) } + device).sortedBy { it.deviceId }
        }
    }

    private fun enqueueResolve(info: NsdServiceInfo) {
        synchronized(resolveLock) {
            pendingResolve.addLast(info)
            pumpResolveLocked()
        }
    }

    private fun pumpResolveLocked() {
        if (resolving) return
        if (pendingResolve.isEmpty()) return
        val next = pendingResolve.removeFirst()
        resolving = true
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "Resolve failed ${serviceInfo.serviceName}: $errorCode")
                synchronized(resolveLock) {
                    resolving = false
                    pumpResolveLocked()
                }
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val host = ipv4Host(serviceInfo)
                val port = serviceInfo.port
                val id = serviceInfo.attributes["id"]?.toString(Charsets.UTF_8)
                    ?.takeIf { it.isNotBlank() }
                    ?: serviceInfo.serviceName.trim().lowercase()
                if (!host.isNullOrBlank() && id.isNotBlank() && port > 0) {
                    val device = RemoteDevice(deviceId = id, host = host, port = port)
                    _devices.update { list ->
                        (list.filterNot { it.deviceId.equals(id, true) || deviceKey(it) == deviceKey(device) } + device)
                            .sortedBy { it.deviceId }
                    }
                }
                synchronized(resolveLock) {
                    resolving = false
                    pumpResolveLocked()
                }
            }
        }
        runCatching {
            nsdManager.resolveService(next, listener)
        }.onFailure {
            Log.w(TAG, "resolveService: ${it.message}")
            resolving = false
            pumpResolveLocked()
        }
    }

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        multicastLock = wifi.createMulticastLock("pallas-nsd").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseMulticastLock() {
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
    }

    companion object {
        private const val TAG = "RemoteDiscovery"

        fun deviceKey(d: RemoteDevice) = "${d.host}:${d.port}"

        fun ipv4Host(info: NsdServiceInfo): String? {
            if (Build.VERSION.SDK_INT >= 34) {
                info.hostAddresses.forEach { addr ->
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
            val host = info.host ?: return null
            if (host is Inet4Address && !host.isLoopbackAddress) {
                return host.hostAddress
            }
            val text = host.hostAddress ?: return null
            // Skip IPv6 (OkHttp to link-local without a zone id fails on LAN).
            if (text.contains(':')) return null
            return text
        }
    }
}
