package com.vizvag.shieldvideo.playback.remote

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Last confirmed room identities and endpoints. Refresh names whenever a room responds.
 */
object RemoteKnownDevices {
    private const val PREFS = "pallas_remote_known"
    private const val KEY = "devices"
    private const val MAX = 16

    fun load(context: Context): List<RemoteDevice> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
            .orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val host = obj.optString("host").trim()
                    val port = obj.optInt("port")
                    if (host.isBlank() || port <= 0) continue
                    add(RemoteDevice(deviceId = obj.optString("deviceId"), host = host, port = port))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun remember(context: Context, devices: List<RemoteDevice>) {
        val merged = (devices + load(context)).distinctBy { "${it.host}:${it.port}" }.take(MAX)
        val arr = JSONArray()
        merged.forEach { d ->
            arr.put(
                JSONObject()
                    .put("deviceId", d.deviceId)
                    .put("host", d.host)
                    .put("port", d.port),
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, arr.toString())
            .apply()
    }
}
