package com.vizvag.shieldvideo.ui.podcast

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Fired after LAN `/v1/podcasts/refresh` so an open Podcasts screen reloads from cache. */
object PodcastCatalogRequests {
    private val _updated = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val updated: SharedFlow<Unit> = _updated.asSharedFlow()

    fun notifyUpdated() {
        _updated.tryEmit(Unit)
    }
}
