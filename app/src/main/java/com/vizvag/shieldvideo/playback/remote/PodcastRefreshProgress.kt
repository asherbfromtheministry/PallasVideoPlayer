package com.vizvag.shieldvideo.playback.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PodcastRefreshStatus(
    val current: Int = 0,
    val total: Int = 0,
    val title: String = "",
    val running: Boolean = false,
)

/** Live RSS refresh counters so remotes can show `2 / 50 podcasts updated`. */
object PodcastRefreshProgress {
    private val _status = MutableStateFlow(PodcastRefreshStatus())
    val status: StateFlow<PodcastRefreshStatus> = _status.asStateFlow()

    fun current(): PodcastRefreshStatus = _status.value

    fun begin(total: Int) {
        _status.value = PodcastRefreshStatus(current = 0, total = total, running = true)
    }

    fun step(current: Int, total: Int, title: String) {
        _status.value = PodcastRefreshStatus(
            current = current,
            total = total,
            title = title,
            running = true,
        )
    }

    fun finish() {
        _status.value = _status.value.copy(running = false)
    }
}
