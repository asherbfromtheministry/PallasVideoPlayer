package com.vizvag.shieldvideo.ui.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PendingBrowseFolder(
    val share: String,
    val pathStack: List<String>,
    val flatView: Boolean = false,
)

/**
 * One-shot intents for returning to the NAS browser from Music / Radio / Live TV
 * (share selection or Search on the shared rail), and for LAN remotes opening a folder.
 */
object BrowseNavRequests {
    private val lock = Any()
    private var pending: PendingBrowseNavigation? = null

    private val _folder = MutableStateFlow<PendingBrowseFolder?>(null)
    val folder: StateFlow<PendingBrowseFolder?> = _folder.asStateFlow()

    fun requestShare(share: String) {
        synchronized(lock) {
            pending = PendingBrowseNavigation(selectedShare = share)
        }
    }

    fun requestOpenSearch() {
        synchronized(lock) {
            pending = (pending ?: PendingBrowseNavigation()).copy(openSearch = true)
        }
    }

    fun requestFolder(share: String, pathStack: List<String>, flatView: Boolean = false) {
        synchronized(lock) {
            pending = PendingBrowseNavigation(
                selectedShare = share,
                pathStack = pathStack,
                flatView = flatView,
                openSearch = pending?.openSearch == true,
            )
            _folder.value = PendingBrowseFolder(share, pathStack, flatView)
        }
    }

    fun hasPending(): Boolean = synchronized(lock) { pending != null || _folder.value != null }

    fun takeShare(): String? {
        synchronized(lock) {
            val share = pending?.selectedShare
            pending = pending?.copy(selectedShare = null)?.takeUnless { it.isEmpty() }
            return share
        }
    }

    fun takeFolder(): PendingBrowseFolder? {
        synchronized(lock) {
            val value = _folder.value
            _folder.value = null
            if (value != null) pending = null
            return value
        }
    }

    fun takeOpenSearch(): Boolean {
        synchronized(lock) {
            val open = pending?.openSearch == true
            pending = pending?.copy(openSearch = false)?.takeUnless { it.isEmpty() }
            return open
        }
    }

    /** Consume any pending browser navigation in one shot (share, folder, or search). */
    fun consumePending(): PendingBrowseNavigation? {
        synchronized(lock) {
            val value = pending
            pending = null
            _folder.value = null
            return value
        }
    }
}

/** Atomic target for [BrowseNavRequests] — applied before any settings reload refresh. */
data class PendingBrowseNavigation(
    val selectedShare: String? = null,
    val pathStack: List<String> = emptyList(),
    val flatView: Boolean = false,
    val openSearch: Boolean = false,
) {
    fun isEmpty(): Boolean = selectedShare == null && pathStack.isEmpty() && !flatView && !openSearch
}
