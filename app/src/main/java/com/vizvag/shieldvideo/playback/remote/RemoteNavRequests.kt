package com.vizvag.shieldvideo.playback.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Sticky navigation intents so remote play can bring the right screen forward.
 * Kept until the UI consumes it while RESUMED — avoids dropping the route while
 * Pallas is paused under VLC or restarting after stop.
 */
object RemoteNavRequests {
    class Request internal constructor(val route: String, val source: String, val requestedAtMs: Long) {
        fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean =
            nowMs - requestedAtMs in 0..MAX_ROUTE_AGE_MS
    }

    private val _pendingRoute = MutableStateFlow<Request?>(null)
    val pendingRoute: StateFlow<Request?> = _pendingRoute.asStateFlow()

    fun requestRoute(route: String, source: String = "remote") {
        val trimmed = route.trim()
        if (trimmed.isEmpty()) return
        _pendingRoute.value = Request(trimmed, source, System.currentTimeMillis())
    }

    fun discardThrough(launchedAtMs: Long) {
        _pendingRoute.update { request -> request?.takeIf { it.requestedAtMs > launchedAtMs } }
    }

    fun consume(request: Request): Boolean = _pendingRoute.compareAndSet(request, null)

    private const val MAX_ROUTE_AGE_MS = 30_000L
}
