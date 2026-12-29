package com.vizvag.shieldvideo.playback.iptv

import com.vizvag.shieldvideo.data.iptv.IptvWatchTime

internal class IptvWatchTimer {
    enum class Phase { INACTIVE, PLAYING, BUFFERING }

    var phase = Phase.INACTIVE
        private set
    private var sinceMs = 0L
    private var playingMs = 0L
    private var bufferingMs = 0L

    fun transition(next: Phase, nowMs: Long) {
        accrue(nowMs)
        phase = next
    }

    fun drain(nowMs: Long): IptvWatchTime {
        accrue(nowMs)
        val elapsed = IptvWatchTime(playingMs, bufferingMs)
        playingMs = 0L
        bufferingMs = 0L
        return elapsed
    }

    private fun accrue(nowMs: Long) {
        val elapsedMs = nowMs - sinceMs
        when (phase) {
            Phase.INACTIVE -> Unit
            Phase.PLAYING -> playingMs += elapsedMs
            Phase.BUFFERING -> bufferingMs += elapsedMs
        }
        sinceMs = nowMs
    }
}
