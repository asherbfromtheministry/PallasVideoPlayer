package com.vizvag.shieldvideo.playback.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Inet4Address
import java.util.concurrent.TimeUnit

/**
 * Fallback when NSD fails: probe this subnet's :8765 for Pallas /v1/status.
 * Last-known hosts are probed first (including fallback ports).
 */
object RemoteLanProbe {
    private val http = OkHttpClient.Builder()
        .connectTimeout(400, TimeUnit.MILLISECONDS)
        .readTimeout(1, TimeUnit.SECONDS)
        .callTimeout(1500, TimeUnit.MILLISECONDS)
        .build()

    suspend fun scan(
        context: Context,
        extra: List<RemoteDevice> = emptyList(),
    ): List<RemoteDevice> = withContext(Dispatchers.IO) {
        val self = ipv4Address(context)
        val prefix = self?.substringBeforeLast('.')
        coroutineScope {
            val permits = Semaphore(24)
            val extras = extra.distinctBy { "${it.host}:${it.port}" }.map { device ->
                async {
                    if (device.host == self) return@async null
                    permits.withPermit {
                        probe(device.host, device.port)
                            ?: nearbyPorts(device.port).firstNotNullOfOrNull { probe(device.host, it) }
                    }
                }
            }
            val subnet = if (prefix.isNullOrBlank()) {
                emptyList()
            } else {
                (1..254).map { host ->
                    async {
                        val ip = "$prefix.$host"
                        if (ip == self) return@async null
                        permits.withPermit { probe(ip, RemoteControlHttpServer.PREFERRED_PORT) }
                    }
                }
            }
            (extras + subnet).awaitAll().filterNotNull()
                .distinctBy { "${it.host}:${it.port}" }
        }
    }

    fun probe(host: String, port: Int): RemoteDevice? = try {
        val base = "http://$host:$port"
        val ping = Request.Builder().url("$base/v1/ping").get().build()
        http.newCall(ping).execute().use { response ->
            when {
                response.isSuccessful -> {
                    val json = JSONObject(response.body?.string().orEmpty())
                    if (json.optString("service") != "pallas") null
                    else RemoteDevice(json.optString("deviceId").ifBlank { host }, host, port)
                }
                response.code == 404 || response.code == 405 -> {
                    val legacy = Request.Builder().url("$base/v1/status").get().build()
                    http.newCall(legacy).execute().use { statusResponse ->
                        if (!statusResponse.isSuccessful) null else {
                            val json = JSONObject(statusResponse.body?.string().orEmpty())
                            if (!json.has("deviceId") || !json.has("mode")) null
                            else RemoteDevice(json.optString("deviceId").ifBlank { host }, host, port)
                        }
                    }
                }
                else -> null
            }
        }
    } catch (_: Exception) { null }

    fun ipv4Address(context: Context): String? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val network = cm.activeNetwork ?: return null
        val props: LinkProperties = cm.getLinkProperties(network) ?: return null
        val addr = props.linkAddresses
            .mapNotNull { it.address as? Inet4Address }
            .firstOrNull { !it.isLoopbackAddress }
            ?: return null
        return addr.hostAddress
    }

    private fun nearbyPorts(port: Int): IntRange {
        val preferred = RemoteControlHttpServer.PREFERRED_PORT
        if (port == preferred) return (preferred + 1)..(preferred + 8)
        return preferred..(preferred + 8)
    }
}
