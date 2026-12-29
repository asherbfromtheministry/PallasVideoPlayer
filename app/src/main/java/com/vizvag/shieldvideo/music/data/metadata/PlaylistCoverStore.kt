package com.vizvag.shieldvideo.music.data.metadata

import android.content.Context
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Size
import com.vizvag.shieldvideo.music.data.local.TrackEntity
import com.vizvag.shieldvideo.music.player.QueueManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-track playlist art.
 *
 * Loads:
 * - Near the playhead (always)
 * - Visible playlist rows when the drawer scrolls (viewport)
 *
 * Resolution order matches the player track tile:
 * 1. Deezer / iTunes track art (artist + title)
 * 2. Local NAS folder cover
 * 3. Remote album art
 *
 * Coil is warmed at playlist thumb size so rows paint quickly.
 * Full-queue preload is intentionally avoided — 1000-track compilations ANR'd Shields.
 */
class PlaylistCoverStore(
    private val context: Context,
    private val queueManager: QueueManager,
    private val coverArtCache: CoverArtCache,
    private val albumArtLookup: AlbumArtLookup,
    private val scope: CoroutineScope,
) {
    private val _covers = MutableStateFlow<Map<String, Any>>(emptyMap())
    val covers: StateFlow<Map<String, Any>> = _covers.asStateFlow()

    private var playheadJob: Job? = null
    private var viewportJob: Job? = null
    private var flushJob: Job? = null
    private val warmedModels = mutableSetOf<String>()
    private val failedKeys = mutableSetOf<String>()
    private val pendingCovers = ConcurrentHashMap<String, Any>()
    private val publishMutex = Mutex()

    init {
        scope.launch {
            combine(queueManager.queue, queueManager.currentIndex) { tracks, index ->
                tracks to index
            }.collect { (tracks, index) ->
                preloadPlayhead(tracks, index)
            }
        }
    }

    fun coverKey(track: TrackEntity): String =
        "tr:${track.id}|${track.nasPath.replace('\\', '/').lowercase()}"

    /** Inject already-resolved art (e.g. now-playing track tile) into the playlist cache. */
    fun putCover(track: TrackEntity, art: Any?) {
        if (art == null) return
        val key = coverKey(track)
        if (_covers.value[key] == art) return
        pendingCovers[key] = art
        synchronized(failedKeys) { failedKeys.remove(key) }
        scheduleFlush()
        scope.launch { warmCoil(art) }
    }

    /**
     * Warm covers for tracks currently (or about to be) on screen while scrolling.
     * Does not cancel playhead preload.
     */
    fun ensureVisibleCovers(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        viewportJob?.cancel()
        viewportJob = scope.launch {
            val gate = Semaphore(3)
            tracks.map { track ->
                async {
                    gate.withPermit { loadTrackArt(track) }
                }
            }.awaitAll()
            flushPendingNow()
        }
    }

    /** Drop all cached covers (e.g. after clear playlist). */
    fun clear() {
        playheadJob?.cancel()
        viewportJob?.cancel()
        flushJob?.cancel()
        pendingCovers.clear()
        _covers.value = emptyMap()
        synchronized(failedKeys) { failedKeys.clear() }
        synchronized(warmedModels) { warmedModels.clear() }
    }

    private fun preloadPlayhead(tracks: List<TrackEntity>, currentIdx: Int) {
        playheadJob?.cancel()
        if (tracks.isEmpty()) {
            clear()
            return
        }

        val keysInQueue = tracks.asSequence().map(::coverKey).toHashSet()
        val pruned = _covers.value.filterKeys { it in keysInQueue }
        if (pruned.size != _covers.value.size) {
            _covers.value = pruned
        }
        synchronized(failedKeys) {
            failedKeys.retainAll(keysInQueue)
        }

        val center = currentIdx.coerceIn(0, tracks.lastIndex)
        val from = (center - PRELOAD_RADIUS).coerceAtLeast(0)
        val to = (center + PRELOAD_RADIUS).coerceAtMost(tracks.lastIndex)
        val window = tracks.subList(from, to + 1)

        playheadJob = scope.launch {
            val gate = Semaphore(3)
            window.map { track ->
                async {
                    gate.withPermit { loadTrackArt(track) }
                }
            }.awaitAll()
            flushPendingNow()
        }
    }

    private suspend fun loadTrackArt(track: TrackEntity) {
        val key = coverKey(track)
        if (_covers.value[key] != null || pendingCovers.containsKey(key)) return
        synchronized(failedKeys) {
            if (key in failedKeys) return
        }
        val art = runCatching { resolveTrackArt(track) }.getOrNull()
        if (art == null) {
            synchronized(failedKeys) { failedKeys.add(key) }
            return
        }
        pendingCovers[key] = art
        scheduleFlush()
        warmCoil(art)
    }

    private fun scheduleFlush() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch {
            delay(80)
            flushPendingNow()
        }
    }

    private suspend fun flushPendingNow() {
        publishMutex.withLock {
            if (pendingCovers.isEmpty()) return
            val batch = HashMap<String, Any>(pendingCovers.size)
            val iter = pendingCovers.entries.iterator()
            while (iter.hasNext()) {
                val e = iter.next()
                batch[e.key] = e.value
                iter.remove()
            }
            if (batch.isEmpty()) return
            _covers.value = _covers.value + batch
        }
    }

    private suspend fun resolveTrackArt(track: TrackEntity): Any? {
        val artist = track.artistName.trim()
            .ifBlank { track.albumArtist.orEmpty().trim() }
        val title = track.title.trim()

        // 1) Track art — same source as the player's sharp left tile.
        if (artist.isNotBlank() && title.isNotBlank()) {
            albumArtLookup.resolveTrackArtUrl(artist, title)?.let { return it }
        }

        // 2) Local NAS folder cover.
        runCatching { coverArtCache.coverFileForTrack(track) }.getOrNull()?.let { return it }

        // 3) Remote album art fallback.
        val album = track.albumTitle.trim()
        if (album.isNotBlank()) {
            albumArtLookup.resolveCoverUrl(
                localUrl = null,
                artist = artist,
                album = album,
                trackTitle = title,
                albumArtist = track.albumArtist,
                nasPath = track.nasPath,
            )?.let { return it }
        }
        return null
    }

    private suspend fun warmCoil(model: Any) {
        val token = when (model) {
            is String -> model
            is java.io.File -> model.absolutePath
            else -> model.toString()
        }
        synchronized(warmedModels) {
            if (token in warmedModels) return
            warmedModels.add(token)
        }
        withContext(Dispatchers.IO) {
            runCatching {
                context.imageLoader.execute(
                    ImageRequest.Builder(context)
                        .data(model)
                        .size(Size(PLAYLIST_THUMB_PX, PLAYLIST_THUMB_PX))
                        .build(),
                )
            }
        }
    }

    companion object {
        /** ~28dp playlist thumb at 4×. */
        private const val PLAYLIST_THUMB_PX = 112
        /** Warm covers near the playhead; scrolling uses [ensureVisibleCovers] for the viewport. */
        private const val PRELOAD_RADIUS = 24
    }
}
