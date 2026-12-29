package com.vizvag.shieldvideo.playback.remote

/** A single Wi-Fi timeout is not proof a TV is offline. Continue probing failed devices. */
internal class RemoteReachability(private val failureThreshold: Int = 3) {
    private val misses = mutableMapOf<String, Int>()
    private val reachable = mutableMapOf<String, Boolean?>()
    fun record(key: String, success: Boolean): Boolean? {
        if (success) { misses[key] = 0; reachable[key] = true }
        else {
            val count = (misses[key] ?: 0) + 1
            misses[key] = count
            if (count >= failureThreshold) reachable[key] = false
        }
        return reachable[key]
    }
}
