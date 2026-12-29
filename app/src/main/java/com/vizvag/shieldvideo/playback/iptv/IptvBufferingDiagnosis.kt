package com.vizvag.shieldvideo.playback.iptv

/** Evidence-based hints: stream throughput is not a test of the user's internet plan. */
internal data class IptvBufferingEvidence(
    val receivedBps: Long? = null,
    val requiredBps: Long? = null,
    val noDataSeconds: Long = 0,
    val connected: Boolean? = null,
    val weakWifi: Boolean = false,
    val requestFailure: String? = null,
)

internal fun diagnoseIptvBuffering(e: IptvBufferingEvidence): String = when {
    e.connected == false -> "Connection problem: no active network connection"
    e.requestFailure?.startsWith("Provider server error") == true ->
        "Provider problem: server returned an error"
    e.requestFailure?.contains("HTTP 429") == true ->
        "Provider problem: server is limiting requests"
    e.requestFailure?.contains("HTTP 401") == true || e.requestFailure?.contains("HTTP 403") == true ->
        "Provider denied access: check subscription or connection limit"
    e.weakWifi && (e.noDataSeconds >= 5 || isSlow(e)) ->
        "Likely connection problem: weak Wi-Fi signal and slow stream delivery"
    isSlow(e) -> "Stream delivery too slow for this quality\nCould be your connection or the provider; stream speed alone cannot distinguish them"
    e.noDataSeconds >= 5 ->
        "Stream delivery stopped\nProvider or network path may be stalled; cause is unconfirmed"
    e.receivedBps != null && e.requiredBps != null && e.receivedBps >= e.requiredBps * 1.2 ->
        "Recent download speed was sufficient; waiting for playable stream data"
    else -> "Measuring stream speed to identify the likely cause"
}

private fun isSlow(e: IptvBufferingEvidence): Boolean =
    e.receivedBps != null && e.requiredBps != null && e.requiredBps > 0 &&
        e.receivedBps < e.requiredBps * 0.9

/** Rolling samples exclude time when the player deliberately isn't downloading. */
internal class IptvTransferWindow {
    private data class Sample(val at: Long, val bytes: Long, val durationMs: Long)
    private val samples = ArrayDeque<Sample>()
    fun clear() = samples.clear()
    fun add(now: Long, bytes: Long, durationMs: Long) {
        if (bytes >= 0 && durationMs > 0) samples.addLast(Sample(now, bytes, durationMs))
        trim(now)
    }
    fun bitsPerSecond(now: Long): Long? {
        trim(now)
        val duration = samples.sumOf { it.durationMs }
        if (duration < 3_000) return null
        return samples.sumOf { it.bytes } * 8_000 / duration
    }
    private fun trim(now: Long) {
        while (samples.isNotEmpty() && now - samples.first().at > 15_000) samples.removeFirst()
    }
}
