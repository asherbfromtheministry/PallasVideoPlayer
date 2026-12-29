package com.vizvag.shieldvideo.playback.iptv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.common.util.UnstableApi
import com.vizvag.shieldvideo.ShieldVideoApp
import com.vizvag.shieldvideo.playback.iptv.IptvWatchTimer.Phase
import com.vizvag.shieldvideo.ui.iptv.buildIptvExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

data class IptvPlaybackState(
    val channelId: String = "",
    val channelName: String = "",
    val streamUrl: String = "",
    val isPlaying: Boolean = false,
    val preparing: Boolean = false,
    val error: String? = null,
    val retryAttempt: Int = 0,
    val lastFailure: String? = null,
)

/**
 * App-scoped Live TV player for remote control + shared screen binding.
 */
@OptIn(UnstableApi::class)
class IptvPlaybackController(context: Context, private val independentPane: Boolean = false) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val streamBytes = AtomicLong(0L)
    private val httpFactory: DataSource.Factory = CountingDataSourceFactory(
        DefaultHttpDataSource.Factory()
            .setUserAgent("VLC/3.0.20 LibVLC/3.0.20 Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setKeepPostFor302Redirects(true),
        streamBytes,
    )

    private var requestId = 0L
    private var retryAttempt = 0
    private var pendingSwitch: Runnable? = null
    private var pendingRetry: Runnable? = null
    private val watchTimer = IptvWatchTimer()
    private val watchCheckpoint = object : Runnable {
        override fun run() {
            recordWatchTime(SystemClock.uptimeMillis())
            mainHandler.postDelayed(this, WATCH_CHECKPOINT_MS)
        }
    }

    var player: ExoPlayer = buildIptvExoPlayer(appContext)
        private set

    private val _state = MutableStateFlow(IptvPlaybackState())
    val state: StateFlow<IptvPlaybackState> = _state.asStateFlow()

    init {
        attachListener(player)
    }

    private fun attachListener(p: ExoPlayer) {
        p.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val phase = when {
                    player.currentMediaItem?.mediaId != requestId.toString() ||
                        !player.playWhenReady ||
                        player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> Phase.INACTIVE
                    player.isPlaying -> Phase.PLAYING
                    pendingRetry != null || player.playbackState == Player.STATE_BUFFERING -> Phase.BUFFERING
                    else -> Phase.INACTIVE
                }
                updateWatchPhase(phase)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    _state.update { it.copy(preparing = false, error = null) }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val failedRequest = p.currentMediaItem?.mediaId?.toLongOrNull() ?: return
                if (failedRequest != requestId || _state.value.streamUrl.isBlank()) return
                if (retryAttempt >= MAX_RETRIES) {
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            preparing = false,
                            error = describeIptvFailure(error),
                            lastFailure = describeIptvFailure(error),
                        )
                    }
                    return
                }
                retryAttempt++
                _state.update { it.copy(preparing = true, retryAttempt = retryAttempt, lastFailure = describeIptvFailure(error)) }
                pendingRetry?.let(mainHandler::removeCallbacks)
                pendingRetry = Runnable {
                    if (failedRequest != requestId) return@Runnable
                    pendingRetry = null
                    prepareCurrentRequest(failedRequest, retryAttempt, playWhenReady = p.playWhenReady)
                }.also { mainHandler.postDelayed(it, RETRY_DELAY_MS) }
            }
        })
    }

    /**
     * UI zaps are deliberately coalesced. A burst of D-pad events should prepare only the
     * newest channel instead of tearing MediaCodec down and up for every intermediate row.
     */
    fun requestChannel(channelId: String, channelName: String, streamUrl: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { requestChannel(channelId, channelName, streamUrl) }
            return
        }
        pendingSwitch?.let(mainHandler::removeCallbacks)
        val switch = Runnable { playChannel(channelId, channelName, streamUrl) }
        pendingSwitch = switch
        mainHandler.postDelayed(switch, ZAP_COALESCE_MS)
    }

    fun playChannel(channelId: String, channelName: String, streamUrl: String) {
        if (streamUrl.isBlank()) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { playChannel(channelId, channelName, streamUrl) }
            return
        }
        pendingSwitch?.let(mainHandler::removeCallbacks)
        pendingSwitch = null
        if (_state.value.channelId == channelId &&
            _state.value.streamUrl == streamUrl &&
            player.mediaItemCount > 0 &&
            _state.value.error == null
        ) {
            return
        }
        pendingRetry?.let(mainHandler::removeCallbacks)
        pendingRetry = null
        if (!independentPane) stopOtherPlayers()
        updateWatchPhase(Phase.INACTIVE)
        requestId++
        retryAttempt = 0
        streamBytes.set(0L)
        _state.value = IptvPlaybackState(
            channelId = channelId,
            channelName = channelName,
            streamUrl = streamUrl,
            preparing = true,
        )
        prepareCurrentRequest(requestId, attempt = 0)
    }

    private fun prepareCurrentRequest(expectedRequestId: Long, attempt: Int, playWhenReady: Boolean = true) {
        if (expectedRequestId != requestId) return
        val current = _state.value
        if (current.streamUrl.isBlank()) return
        runCatching {
            player.playWhenReady = false
            player.stop()
            player.clearMediaItems()
            val item = MediaItem.Builder()
                .setUri(current.streamUrl)
                .setMediaId(expectedRequestId.toString())
                .build()
            val looksHls = current.streamUrl.contains(".m3u8", ignoreCase = true) ||
                current.streamUrl.contains("/hls/", ignoreCase = true)
            val useHls = when (attempt) {
                0 -> looksHls
                1 -> !looksHls
                2 -> true
                else -> false
            }
            val source = if (useHls) {
                HlsMediaSource.Factory(httpFactory).createMediaSource(item)
            } else {
                val progressiveItem = if (attempt <= 1) {
                    item.buildUpon().setMimeType(MimeTypes.VIDEO_MP2T).build()
                } else {
                    item
                }
                ProgressiveMediaSource.Factory(httpFactory).createMediaSource(progressiveItem)
            }
            player.setMediaSource(source, true)
            player.prepare()
            player.playWhenReady = playWhenReady
        }.onFailure { error ->
            if (expectedRequestId == requestId) {
                updateWatchPhase(Phase.INACTIVE)
                _state.update {
                    it.copy(
                        isPlaying = false,
                        preparing = false,
                        error = describeIptvFailure(error),
                    )
                }
            }
        }
    }

    fun play() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { play() }
            return
        }
        if (player.mediaItemCount > 0) {
            player.playWhenReady = true
            player.play()
        } else {
            val s = _state.value
            if (s.streamUrl.isNotBlank()) {
                playChannel(s.channelId, s.channelName, s.streamUrl)
            }
        }
    }

    fun pause() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { pause() }
            return
        }
        player.playWhenReady = false
        player.pause()
    }

    fun toggle() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { toggle() }
            return
        }
        if (player.isPlaying) pause() else play()
    }

    fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { stop() }
            return
        }
        updateWatchPhase(Phase.INACTIVE)
        requestId++
        pendingSwitch?.let(mainHandler::removeCallbacks)
        pendingSwitch = null
        pendingRetry?.let(mainHandler::removeCallbacks)
        pendingRetry = null
        runCatching {
            player.playWhenReady = false
            player.pause()
            player.stop()
            player.clearMediaItems()
        }
        _state.value = IptvPlaybackState()
    }

    private fun updateWatchPhase(next: Phase) {
        val previous = watchTimer.phase
        if (next == previous) return
        val nowMs = SystemClock.uptimeMillis()
        watchTimer.transition(next, nowMs)
        if (next == Phase.INACTIVE) {
            mainHandler.removeCallbacks(watchCheckpoint)
            recordWatchTime(nowMs)
        } else if (previous == Phase.INACTIVE) {
            mainHandler.postDelayed(watchCheckpoint, WATCH_CHECKPOINT_MS)
        }
    }

    private fun recordWatchTime(nowMs: Long) {
        val channelId = _state.value.channelId
        val elapsed = watchTimer.drain(nowMs)
        if (channelId.isNotBlank()) (appContext as? ShieldVideoApp)?.iptvReliability?.record(channelId, elapsed)
    }

    /** Cancel pending switches/retries before releasing a pane's native decoder. */
    fun release() {
        stop()
        player.release()
    }

    fun downloadedBytes(): Long = streamBytes.get()

    fun isActive(): Boolean {
        val state = _state.value
        if (state.channelId.isNotBlank()) return true
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        return player.mediaItemCount > 0
    }

    private fun stopOtherPlayers() {
        val app = appContext as? ShieldVideoApp ?: return
        runCatching { app.musicModule.playerController.stop() }
        runCatching { app.musicModule.audiobookPlayerController.stop() }
        runCatching { app.radioPlayback.stop() }
        runCatching { app.podcastPlayback.stop() }
        runCatching { app.youtubePlayback.stop() }
    }

    private class CountingDataSourceFactory(
        private val upstream: DataSource.Factory,
        private val bytes: AtomicLong,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = CountingDataSource(upstream.createDataSource(), bytes)
    }

    private class CountingDataSource(
        private val upstream: DataSource,
        private val bytes: AtomicLong,
    ) : DataSource by upstream {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = upstream.read(buffer, offset, length)
            if (read > 0) bytes.addAndGet(read.toLong())
            return read
        }
    }

    private companion object {
        const val MAX_RETRIES = 3
        const val ZAP_COALESCE_MS = 120L
        const val RETRY_DELAY_MS = 180L
        const val WATCH_CHECKPOINT_MS = 5_000L
    }
}

/** Only expose controlled descriptions: exception messages can contain subscription URLs. */
internal fun describeIptvFailure(error: Throwable): String {
    val causes = generateSequence(error) { it.cause }.take(12).toList()
    val http = causes.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    if (http != null) return when (http.responseCode) {
        401, 403 -> "Provider denied access (HTTP ${http.responseCode})"
        404 -> "Stream not found (HTTP 404)"
        429 -> "Provider request limit reached (HTTP 429)"
        in 500..599 -> "Provider server error (HTTP ${http.responseCode})"
        else -> "Stream request failed (HTTP ${http.responseCode})"
    }
    if (causes.any { it is java.net.UnknownHostException }) return "Cannot resolve provider address"
    if (causes.any { it is java.net.SocketTimeoutException }) return "Connection or stream read timed out"
    if (causes.any { it is java.net.ConnectException }) return "Cannot connect to provider"
    if (causes.any { it is javax.net.ssl.SSLException }) return "Secure connection failed"
    val playback = causes.filterIsInstance<PlaybackException>().firstOrNull()
    return when (playback?.errorCode) {
        2001 -> "Network connection failed"
        2002 -> "Connection or stream read timed out"
        in 3000..3999 -> "Stream format could not be read"
        in 4000..4999 -> "Video or audio decoder failed or format unsupported"
        in 6000..6999 -> "Protected stream could not be opened"
        else -> playback?.let { "Playback failed (${it.errorCodeName})" } ?: "Unable to start stream"
    }
}
