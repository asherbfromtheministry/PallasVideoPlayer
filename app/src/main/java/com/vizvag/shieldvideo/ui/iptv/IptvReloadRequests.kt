package com.vizvag.shieldvideo.ui.iptv

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * LAN `/v1/iptv/refresh` hydrates the repository, then emits here so an open
 * Live TV screen rebuilds rows without a second network fetch.
 */
object IptvReloadRequests {
    private val _refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val refresh: SharedFlow<Unit> = _refresh.asSharedFlow()

    fun requestUiRefresh() {
        _refresh.tryEmit(Unit)
    }
}
