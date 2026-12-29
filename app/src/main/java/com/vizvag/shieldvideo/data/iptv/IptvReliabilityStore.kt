package com.vizvag.shieldvideo.data.iptv

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class IptvWatchTime(val playingMs: Long = 0, val bufferingMs: Long = 0) {
    val scoreInTenths: Int?
        get() {
            val totalMs = playingMs + bufferingMs
            if (totalMs == 0L) return null
            // Round down so a channel that buffered never displays 100%.
            return (playingMs.toDouble() / totalMs * 1_000).toInt()
        }

    operator fun plus(other: IptvWatchTime) = IptvWatchTime(
        playingMs + other.playingMs,
        bufferingMs + other.bufferingMs,
    )
}

/** Local playback totals. Channel IDs already identify the specific playlist stream URL. */
internal class IptvReliabilityStore(context: Context) {
    private val prefs = context.getSharedPreferences("iptv_reliability", Context.MODE_PRIVATE)
    private val scores = MutableStateFlow(buildMap {
        prefs.all.forEach { (channelId, raw) ->
            decode(raw as? String).scoreInTenths?.let { put(channelId, it) }
        }
    })
    val scoresInTenths = scores.asStateFlow()

    @Synchronized
    fun record(channelId: String, watchTime: IptvWatchTime) {
        if (watchTime.playingMs == 0L && watchTime.bufferingMs == 0L) return
        val total = decode(prefs.getString(channelId, null)) + watchTime
        prefs.edit().putString(channelId, "${total.playingMs}:${total.bufferingMs}").apply()
        val score = checkNotNull(total.scoreInTenths)
        if (scores.value[channelId] != score) scores.value = scores.value + (channelId to score)
    }

    private fun decode(raw: String?): IptvWatchTime {
        val parts = raw?.split(':', limit = 2) ?: return IptvWatchTime()
        return IptvWatchTime(
            playingMs = parts[0].toLongOrNull()?.coerceAtLeast(0) ?: 0,
            bufferingMs = parts.getOrNull(1)?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
        )
    }
}
