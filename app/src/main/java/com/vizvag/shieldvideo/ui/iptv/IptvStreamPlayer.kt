package com.vizvag.shieldvideo.ui.iptv

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.mutableIntStateOf
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.Player
import android.os.SystemClock
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.content.Context
import com.vizvag.shieldvideo.R
import com.vizvag.shieldvideo.data.iptv.IptvChannel
import com.vizvag.shieldvideo.ui.theme.LocalScreenChrome
import com.vizvag.shieldvideo.ui.theme.TextMuted
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Keep Live TV buffers small so zapping many channels does not balloon native memory. */
private const val IPTV_MIN_BUFFER_MS = 2_500
private const val IPTV_MAX_BUFFER_MS = 10_000
private const val IPTV_PLAYBACK_BUFFER_MS = 750
private const val IPTV_REBUFFER_MS = 1_500
private const val IPTV_TARGET_BUFFER_BYTES = 8 * 1024 * 1024

/**
 * ExoPlayer for Live TV with FFmpeg audio fallback so AC-3 / E-AC-3 streams still play
 * when the device MediaCodec path does not support them.
 */
@OptIn(UnstableApi::class)
fun buildIptvExoPlayer(context: Context): ExoPlayer {
    val appContext = context.applicationContext
    val renderersFactory = DefaultRenderersFactory(appContext)
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        .setEnableDecoderFallback(true)
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            IPTV_MIN_BUFFER_MS,
            IPTV_MAX_BUFFER_MS,
            IPTV_PLAYBACK_BUFFER_MS,
            IPTV_REBUFFER_MS
        )
        .setTargetBufferBytes(IPTV_TARGET_BUFFER_BYTES)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
    // Prefer the highest advertised video rung (not bandwidth-adaptive downshifts).
    val trackSelector = DefaultTrackSelector(appContext).apply {
        parameters = buildUponParameters()
            .setForceHighestSupportedBitrate(true)
            .setMaxVideoBitrate(Int.MAX_VALUE)
            .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            .setViewportSize(/* width= */ Int.MAX_VALUE, /* height= */ Int.MAX_VALUE, /* orientationMayChange= */ true)
            .build()
    }
    return ExoPlayer.Builder(appContext, renderersFactory)
        .setLoadControl(loadControl)
        .setTrackSelector(trackSelector)
        .build()
        .apply {
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = true
            volume = 1f
        }
}

/**
 * Owns a single ExoPlayer for Live TV preview / fullscreen so channel zaps reuse one instance.
 * Pauses/stops on background so audio does not leak after Home / app close.
 * Channel switching and retries are serialized by the app-scoped playback controller.
 */
@Composable
fun rememberIptvExoPlayer(): ExoPlayer {
    val app = com.vizvag.shieldvideo.ShieldVideoApp.instance
    val player = app.iptvPlayback.player
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(player, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    app.iptvPlayback.pause()
                    // Hard stop on leave — Quit = silence
                    if (event == Lifecycle.Event.ON_STOP) {
                        app.iptvPlayback.stop()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // App-scoped player — do not release here
        }
    }
    return player
}

data class AudioTrackDetail(
    val label: String?,
    val language: String?,
    val codec: String?,
    val channelCount: Int,
    val sampleRate: Int,
    val bitrate: Int,
    val selected: Boolean,
    val supported: Boolean
)

data class AudioTrackStatus(
    val typeLabel: String? = null,
    val trackCount: Int = 0,
    val tracks: List<AudioTrackDetail> = emptyList(),
    val notice: String? = null
)

/** Reports the selected audio layout and explains missing/unsupported audio. */
@Composable
fun rememberAudioTrackStatus(player: ExoPlayer, channelId: String?): AudioTrackStatus {
    var status by remember { mutableStateOf(AudioTrackStatus()) }
    DisposableEffect(player, channelId) {
        status = AudioTrackStatus()
        fun evaluate(tracks: Tracks) {
            if (tracks.groups.isEmpty()) return
            val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            val notice = when {
                audioGroups.isEmpty() -> "No audio track in stream"
                audioGroups.none { it.isSupported } -> {
                    val mimes = audioGroups.flatMap { group ->
                        (0 until group.length).map { i ->
                            group.getTrackFormat(i).sampleMimeType
                                ?.substringAfter("audio/")?.uppercase() ?: "?"
                        }
                    }.distinct()
                    "Audio codec not supported (${mimes.joinToString()})"
                }
                else -> null
            }
            val selectedFormat = audioGroups.firstNotNullOfOrNull { group ->
                (0 until group.length)
                    .firstOrNull { group.isTrackSelected(it) }
                    ?.let { group.getTrackFormat(it) }
            }
            val fallbackFormat = audioGroups.firstNotNullOfOrNull { group ->
                (0 until group.length)
                    .firstOrNull { group.isTrackSupported(it) }
                    ?.let { group.getTrackFormat(it) }
            }
            val format = selectedFormat ?: fallbackFormat
            val trackDetails = audioGroups.flatMap { group ->
                (0 until group.length).map { index ->
                    val item = group.getTrackFormat(index)
                    AudioTrackDetail(
                        label = item.label,
                        language = item.language,
                        codec = item.codecs ?: item.sampleMimeType?.substringAfter("audio/"),
                        channelCount = item.channelCount,
                        sampleRate = item.sampleRate,
                        bitrate = item.averageBitrate.takeIf { it != Format.NO_VALUE }
                            ?: item.peakBitrate.takeIf { it != Format.NO_VALUE }
                            ?: Format.NO_VALUE,
                        selected = group.isTrackSelected(index),
                        supported = group.isTrackSupported(index)
                    )
                }
            }
            val typeLabel = when {
                format == null -> null
                format.sampleMimeType == MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
                format.channelCount == 1 -> "Mono"
                format.channelCount == 2 -> "Stereo"
                format.channelCount == 3 -> "3.0"
                format.channelCount == 4 -> "Quad"
                format.channelCount == 5 -> "5.0"
                format.channelCount == 6 -> "5.1"
                format.channelCount == 7 -> "6.1"
                format.channelCount == 8 -> "7.1"
                format.channelCount > 0 -> "${format.channelCount}ch"
                else -> null
            }
            status = AudioTrackStatus(
                typeLabel = typeLabel,
                trackCount = audioGroups.sumOf { it.length },
                tracks = trackDetails,
                notice = notice
            )
        }
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) = evaluate(tracks)
        }
        player.addListener(listener)
        evaluate(player.currentTracks)
        onDispose { player.removeListener(listener) }
    }
    return status
}

/**
 * Total bytes downloaded for the main Live TV stream. Live playback consumes at the
 * stream's real rate, so bytes-per-second over a window ≈ the total mux bitrate —
 * IPTV containers almost never declare one.
 */
@Composable
fun BindIptvStream(
    player: ExoPlayer,
    channel: IptvChannel?,
    controller: com.vizvag.shieldvideo.playback.iptv.IptvPlaybackController =
        com.vizvag.shieldvideo.ShieldVideoApp.instance.iptvPlayback,
    onError: (String?) -> Unit = {},
) {
    check(player === controller.player) { "IPTV stream must be bound to its owning controller" }
    val playback by controller.state.collectAsState()

    LaunchedEffect(player, channel?.id, channel?.streamUrl) {
        if (channel == null || channel.streamUrl.isBlank()) {
            controller.stop()
            return@LaunchedEffect
        }
        controller.requestChannel(
            channel.id,
            channel.name,
            channel.streamUrl.trim(),
        )
    }

    LaunchedEffect(playback.error, playback.channelId, channel?.id) {
        if (channel == null || playback.channelId == channel.id) onError(playback.error)
    }
}

@Composable
fun IptvPlayerSurface(
    player: ExoPlayer,
    modifier: Modifier = Modifier,
    useController: Boolean = false,
    resizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT,
    /** SurfaceView preserves HDR; host it as a stable background with UI overlays above it. */
    useSurfaceView: Boolean = false
) {
    val layout = if (useSurfaceView) R.layout.iptv_player_view_surface else R.layout.iptv_player_view
    Box(modifier = modifier) {
    AndroidView(
        factory = { ctx ->
            (LayoutInflater.from(ctx).inflate(layout, null) as PlayerView).apply {
                this.useController = useController
                this.player = player
                this.resizeMode = resizeMode
                // Compose owns D-pad focus on TV — PlayerView must not steal it (multiview / preview).
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = if (useController) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
                // Prevent Android TV / Google TV ambient mode while Live TV is visible.
                keepScreenOn = true
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setKeepContentOnPlayerReset(true)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = {
            it.player = player
            it.useController = useController
            it.descendantFocusability = if (useController) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
            it.resizeMode = resizeMode
        },
        onRelease = {
            it.keepScreenOn = false
            it.player = null
        },
        modifier = Modifier.fillMaxSize()
    )
        IptvBufferingStatus(player, Modifier.align(Alignment.Center))
    }
}

/** Ground truth pulled from the decoder's output MediaFormat while rendering. */
private data class DecodedVideoInfo(
    val width: Int = 0,
    val height: Int = 0,
    /** [android.media.MediaFormat] COLOR_TRANSFER_* value, 0 when unknown. */
    val colorTransfer: Int = 0
)

data class LiveVideoDetails(
    val width: Int = 0,
    val height: Int = 0,
    /** Highest video height advertised in the current media (HLS/DASH variants). */
    val maxHeight: Int = 0,
    val fps: Int = 0,
    val isHdr: Boolean = false,
    val codec: String? = null,
    val bitrate: Int = Format.NO_VALUE,
    /** Total stream (video+audio mux) bits/s measured from downloaded bytes; 0 until ready. */
    val measuredBitrate: Int = 0,
    val confirmed: Boolean = false
) {
    /** Resolution shown on quality chips — prefer the max available variant. */
    val chipHeight: Int
        get() = max(maxHeight, height)

    val badges: List<String>
        get() {
            if (!confirmed) return emptyList()
            val quality = resolutionBadgeLabel(chipHeight)
            return buildList {
                quality?.let(::add)
                if (fps > 0) add("${fps}fps")
                add(if (isHdr) "HDR" else "SDR")
            }
        }
}

fun resolutionBadgeLabel(height: Int): String? = when {
    height >= 2000 -> "4K"
    height >= 1040 -> "1080p"
    height >= 700 -> "720p"
    height > 0 -> "${height}p"
    else -> null
}

/** Tallest video format listed in [tracks] (adaptive playlists expose every rung). */
fun maxVideoHeightInTracks(tracks: Tracks): Int {
    var maxH = 0
    for (group in tracks.groups) {
        if (group.type != C.TRACK_TYPE_VIDEO) continue
        for (i in 0 until group.length) {
            val h = group.getTrackFormat(i).height
            if (h > maxH) maxH = h
        }
    }
    return maxH
}

/**
 * Detailed live video information and confirmed badges for the playing stream.
 * IPTV containers frequently lie or omit data (declared 1080p/25 with no colour info
 * for a 4K50 HDR feed), so prefer what is actually rendered: resolution and colour
 * transfer from the decoder's output MediaFormat, frame rate measured from frame
 * presentation timestamps. Call once per player and share the result — only one
 * frame-metadata listener can be attached to a player.
 */
@Composable
fun rememberLiveVideoDetails(player: ExoPlayer, channelId: String?): LiveVideoDetails {
    var format by remember { mutableStateOf<Format?>(null) }
    var measuredFps by remember { mutableIntStateOf(0) }
    var measuredBps by remember { mutableIntStateOf(0) }
    var decoded by remember { mutableStateOf(DecodedVideoInfo()) }
    var maxAvailableHeight by remember { mutableIntStateOf(0) }

    DisposableEffect(player, channelId) {
        format = player.videoFormat
        measuredFps = 0
        decoded = DecodedVideoInfo()
        maxAvailableHeight = maxVideoHeightInTracks(player.currentTracks)

        val playerListener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                format = player.videoFormat ?: format
                val listed = maxVideoHeightInTracks(tracks)
                if (listed > 0) maxAvailableHeight = listed
            }
        }
        player.addListener(playerListener)

        // onTracksChanged often fires before the video renderer has a format (leaving
        // codec/bitrate unknown); the renderer's input-format callback is authoritative.
        val analyticsListener = object : AnalyticsListener {
            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                videoFormat: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?
            ) {
                format = videoFormat
            }
        }
        player.addAnalyticsListener(analyticsListener)

        // Runs on the playback thread, once per rendered frame.
        var lastPtsUs = -1L
        var accumUs = 0L
        var frames = 0
        val frameListener = VideoFrameMetadataListener { presentationTimeUs, _, _, mediaFormat ->
            if (mediaFormat != null) {
                val width = when {
                    mediaFormat.containsKey("crop-right") && mediaFormat.containsKey("crop-left") ->
                        mediaFormat.getInteger("crop-right") - mediaFormat.getInteger("crop-left") + 1
                    mediaFormat.containsKey(android.media.MediaFormat.KEY_WIDTH) ->
                        mediaFormat.getInteger(android.media.MediaFormat.KEY_WIDTH)
                    else -> 0
                }
                val height = when {
                    mediaFormat.containsKey("crop-bottom") && mediaFormat.containsKey("crop-top") ->
                        mediaFormat.getInteger("crop-bottom") - mediaFormat.getInteger("crop-top") + 1
                    mediaFormat.containsKey(android.media.MediaFormat.KEY_HEIGHT) ->
                        mediaFormat.getInteger(android.media.MediaFormat.KEY_HEIGHT)
                    else -> 0
                }
                val transfer = if (mediaFormat.containsKey(android.media.MediaFormat.KEY_COLOR_TRANSFER)) {
                    mediaFormat.getInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER)
                } else {
                    0
                }
                val info = DecodedVideoInfo(width, height, transfer)
                if (info != decoded) decoded = info
            }

            // Average presentation-time deltas over ~1s of frames for the real frame rate.
            val deltaUs = presentationTimeUs - lastPtsUs
            lastPtsUs = presentationTimeUs
            if (deltaUs <= 0 || deltaUs > 200_000) {
                accumUs = 0
                frames = 0
                return@VideoFrameMetadataListener
            }
            accumUs += deltaUs
            frames++
            if (frames >= 30) {
                val fps = (1_000_000f * frames / accumUs).roundToInt()
                accumUs = 0
                frames = 0
                if (fps in 10..120 && fps != measuredFps) measuredFps = fps
            }
        }
        player.setVideoFrameMetadataListener(frameListener)

        onDispose {
            player.removeListener(playerListener)
            player.removeAnalyticsListener(analyticsListener)
            player.clearVideoFrameMetadataListener(frameListener)
        }
    }

    LaunchedEffect(player, channelId) {
        val playback = com.vizvag.shieldvideo.ShieldVideoApp.instance.iptvPlayback
        measuredBps = 0
        delay(3_000) // skip the initial buffering burst
        var lastBytes = playback.downloadedBytes()
        var lastAt = SystemClock.elapsedRealtime()
        while (true) {
            delay(5_000)
            val bytes = playback.downloadedBytes()
            val now = SystemClock.elapsedRealtime()
            val bps = ((bytes - lastBytes) * 8_000 / (now - lastAt).coerceAtLeast(1)).toInt()
            lastBytes = bytes
            lastAt = now
            if (bps > 0) measuredBps = bps
        }
    }

    val selected = format
    val playingHeight = decoded.height.takeIf { it > 0 } ?: selected?.height?.takeIf { it > 0 } ?: 0
    val confirmed = decoded.height > 0 && measuredFps > 0
    return LiveVideoDetails(
        width = decoded.width.takeIf { it > 0 } ?: selected?.width?.takeIf { it > 0 } ?: 0,
        height = playingHeight,
        maxHeight = max(maxAvailableHeight, playingHeight),
        fps = measuredFps.takeIf { it > 0 }
            ?: selected?.frameRate?.takeIf { it > 0f }?.roundToInt()
            ?: 0,
        isHdr =
        decoded.colorTransfer == android.media.MediaFormat.COLOR_TRANSFER_ST2084 ||
            decoded.colorTransfer == android.media.MediaFormat.COLOR_TRANSFER_HLG,
        codec = selected?.sampleMimeType?.substringAfter("video/") ?: selected?.codecs,
        bitrate = selected?.averageBitrate?.takeIf { it != Format.NO_VALUE }
            ?: selected?.peakBitrate?.takeIf { it != Format.NO_VALUE }
            ?: Format.NO_VALUE,
        measuredBitrate = measuredBps,
        confirmed = confirmed
    )
}

@Composable
fun ChannelPreviewFrame(
    player: ExoPlayer,
    channel: IptvChannel?,
    nowTitle: String?,
    onOpenFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    /** When false, surface is detached so fullscreen can own the player. */
    attachPlayer: Boolean = true,
    previewError: String? = null
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .border(2.dp, LocalScreenChrome.current.accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .focusProperties { canFocus = false }
            .clickable(enabled = channel != null, onClick = onOpenFullscreen)
    ) {
        if (channel != null && attachPlayer) {
            IptvPlayerSurface(
                player = player,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (channel != null) {
            Text(
                text = channel.name,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
            val footer = buildString {
                if (!previewError.isNullOrBlank()) {
                    append("Preview error: $previewError")
                } else {
                    append("OK again / click preview → fullscreen")
                    if (!nowTitle.isNullOrBlank()) append("\nNow: $nowTitle")
                }
            }
            Text(
                text = footer,
                color = if (previewError != null) Color(0xFFFF8A80) else Color.White.copy(alpha = 0.9f),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Select a channel to preview",
                    color = TextMuted,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/** Poll each surface's own player, including multiview; never borrow another stream's metrics. */
@Composable
private fun IptvBufferingStatus(player: ExoPlayer, modifier: Modifier = Modifier) {
    val controller = com.vizvag.shieldvideo.ShieldVideoApp.instance.iptvPlayback
    val playback by controller.state.collectAsState()
    var message by remember(player) { mutableStateOf<String?>(null) }
    var dismissed by remember(player) { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = message != null && !dismissed) { dismissed = true }
    var loadFailure by remember(player) { mutableStateOf<String?>(null) }
    val transferWindow = remember(player) { com.vizvag.shieldvideo.playback.iptv.IptvTransferWindow() }
    var segmentBitrate by remember(player) { mutableStateOf<Long?>(null) }
    var segmentBitrateAt by remember(player) { mutableStateOf(0L) }
    var transferChannel by remember(player) { mutableStateOf<androidx.media3.common.MediaItem?>(null) }
    val context = LocalContext.current
    DisposableEffect(player) {
        val listener = object : AnalyticsListener {
            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData
            ) {
                if (transferChannel != player.currentMediaItem) return
                if (player !== controller.player && mediaLoadData.dataType == C.DATA_TYPE_MEDIA) {
                    // Completed per-player transfers avoid the shared bandwidth meter,
                    // whose samples can include other multiview streams.
                    transferWindow.add(SystemClock.elapsedRealtime(), loadEventInfo.bytesLoaded, loadEventInfo.loadDurationMs)
                }
                // Segment bytes per media second estimate demand independently of transfer speed.
                val duration = mediaLoadData.mediaEndTimeMs - mediaLoadData.mediaStartTimeMs
                if (mediaLoadData.dataType == C.DATA_TYPE_MEDIA &&
                    mediaLoadData.trackType != C.TRACK_TYPE_AUDIO &&
                    mediaLoadData.mediaStartTimeMs != C.TIME_UNSET &&
                    mediaLoadData.mediaEndTimeMs != C.TIME_UNSET &&
                    duration in 500..60_000 && loadEventInfo.bytesLoaded > 0) {
                    val bps = loadEventInfo.bytesLoaded * 8_000 / duration
                    segmentBitrate = segmentBitrate?.let { (it * 3 + bps) / 4 } ?: bps
                    segmentBitrateAt = SystemClock.elapsedRealtime()
                }
            }
            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean
            ) {
                if (!wasCanceled) loadFailure = com.vizvag.shieldvideo.playback.iptv.describeIptvFailure(error)
            }
        }
        player.addAnalyticsListener(listener)
        onDispose { player.removeAnalyticsListener(listener) }
    }
    LaunchedEffect(player) {
        var mediaId: androidx.media3.common.MediaItem? = null
        var waitingSince = 0L
        var lastBytes = 0L
        var lastDataAt = SystemClock.elapsedRealtime()
        var lastSampleAt = lastDataAt
        var wasLoading = false
        var consumedStartAt = 0L
        var consumedStartBytes = 0L
        var consumedStartPosition = 0L
        var measuredRequiredBps: Long? = null
        var measuredRequiredAt = 0L
        var measuredVideoFormat: Format? = null
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val mainPlayer = player === controller.player
            val currentId = player.currentMediaItem
            if (currentId != mediaId) {
                if (mediaId?.mediaId != currentId?.mediaId) dismissed = false
                mediaId = currentId
                waitingSince = 0L
                lastBytes = if (mainPlayer) controller.downloadedBytes() else 0L
                lastDataAt = now
                lastSampleAt = now
                wasLoading = false
                loadFailure = null
                transferWindow.clear()
                transferChannel = currentId
                segmentBitrate = null
                segmentBitrateAt = 0L
                consumedStartAt = 0L
                measuredRequiredBps = null
                measuredRequiredAt = 0L
                measuredVideoFormat = null
            }
            // Progressive TS often omits bitrate. Estimate bytes per buffered media second
            // across a long stable interval, rather than treating network speed as demand.
            if (mainPlayer && player.isPlaying) {
                val videoFormat = player.videoFormat
                if (videoFormat != measuredVideoFormat) {
                    measuredVideoFormat = videoFormat
                    measuredRequiredBps = null
                    segmentBitrate = null
                    consumedStartAt = 0L
                }
                if (consumedStartAt == 0L) {
                    consumedStartAt = now
                    consumedStartBytes = controller.downloadedBytes()
                    consumedStartPosition = player.bufferedPosition
                } else if (now - consumedStartAt >= 15_000) {
                    val mediaMs = player.bufferedPosition - consumedStartPosition
                    val bytes = controller.downloadedBytes() - consumedStartBytes
                    if (mediaMs in 10_000..30_000 && bytes > 0) {
                        measuredRequiredBps = bytes * 8_000 / mediaMs
                        measuredRequiredAt = now
                    }
                    consumedStartAt = 0L
                }
            } else consumedStartAt = 0L
            if (mainPlayer) {
                val bytes = controller.downloadedBytes()
                if (bytes != lastBytes) lastDataAt = now
                // Ongoing TS requests may never finish: sample actual bytes while loading.
                // Exclude intentional pauses once the player's buffer is full.
                if (wasLoading && player.isLoading && now > lastSampleAt) {
                    transferWindow.add(now, (bytes - lastBytes).coerceAtLeast(0), now - lastSampleAt)
                }
                wasLoading = player.isLoading
                lastSampleAt = now
                lastBytes = bytes
            }
            val failure = player.playerError?.let {
                com.vizvag.shieldvideo.playback.iptv.describeIptvFailure(it)
            } ?: if (mainPlayer) controller.state.value.error else null
            val waiting = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
            if (waiting) {
                if (waitingSince == 0L) waitingSince = now
            } else waitingSince = 0L
            message = when {
                mainPlayer && controller.state.value.preparing && controller.state.value.retryAttempt > 0 ->
                    "Retrying stream (${controller.state.value.retryAttempt}/3)\n${controller.state.value.lastFailure.orEmpty()}"
                failure != null -> "Stream unavailable\n$failure"
                waiting && now - waitingSince >= 3_000 -> buildString {
                    append("Buffering - ${(now - waitingSince) / 1000}s")
                    append("\nBuffer: ${player.totalBufferedDuration.coerceAtLeast(0) / 1000}s")
                    if (mainPlayer) {
                        val idle = (now - lastDataAt) / 1000
                        append(if (idle >= 3) " - No data received for ${idle}s" else " - Receiving stream data")
                    }
                    val received = transferWindow.bitsPerSecond(now)
                    val videoBps = player.videoFormat?.let {
                        it.averageBitrate.takeIf { bps -> bps > 0 }
                            ?: it.peakBitrate.takeIf { bps -> bps > 0 }
                    }?.toLong()
                    val audioBps = player.audioFormat?.let {
                        it.averageBitrate.takeIf { bps -> bps > 0 }
                            ?: it.peakBitrate.takeIf { bps -> bps > 0 }
                    }?.toLong() ?: 0L
                    val required = when {
                        measuredRequiredBps != null && now - measuredRequiredAt < 60_000 -> measuredRequiredBps
                        segmentBitrate != null && now - segmentBitrateAt < 60_000 -> segmentBitrate
                        videoBps != null -> videoBps + audioBps
                        else -> null
                    }
                    val network = readIptvNetwork(context)
                    val idle = if (mainPlayer) (now - lastDataAt) / 1000 else 0L
                    append("\n")
                    append(com.vizvag.shieldvideo.playback.iptv.diagnoseIptvBuffering(
                        com.vizvag.shieldvideo.playback.iptv.IptvBufferingEvidence(
                            receivedBps = received, requiredBps = required, noDataSeconds = idle,
                            connected = network.first, weakWifi = network.second,
                            requestFailure = loadFailure
                        )
                    ))
                    fun mbps(bps: Long) = String.format(java.util.Locale.US, "%.1f Mbps", bps / 1_000_000.0)
                    append("\nDownload: ${received?.let { mbps(it) } ?: "measuring"}")
                    append(" | Stream needs: ${required?.let { "~${mbps(it)}" } ?: "unknown"}")
                    loadFailure?.let { append("\nLast request: $it") }
                }
                else -> null
            }
            if (player.playbackState == Player.STATE_READY) loadFailure = null
            delay(500)
        }
    }
    // Reading state here also keeps retry changes observable between polling ticks.
    val visibleMessage = message.takeIf { !dismissed && (player !== controller.player || playback.channelId.isNotBlank()) }
    visibleMessage?.let { details ->
        androidx.compose.foundation.layout.Column(
            modifier = modifier.padding(12.dp)
                .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            androidx.compose.material3.TextButton(onClick = { dismissed = true }) {
                Text("Dismiss diagnostics (Back)", color = Color.White)
            }
            Text(text = details, color = Color.White, fontSize = 14.sp)
        }
    }
}

/** Missing permission or unavailable signal information is unknown, never a diagnosed fault. */
@Suppress("DEPRECATION")
private fun readIptvNetwork(context: Context): Pair<Boolean?, Boolean> = try {
    val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    val network = connectivity.activeNetwork
    val capabilities = network?.let { connectivity.getNetworkCapabilities(it) }
    val connected = if (network == null) false else
        capabilities?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val wifi = capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
    val rssi = try {
        if (wifi) {
            val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            manager.connectionInfo?.rssi
        } else null
    } catch (_: SecurityException) { null }
    connected to (rssi != null && rssi in -126..-75)
} catch (_: SecurityException) {
    null to false
}
