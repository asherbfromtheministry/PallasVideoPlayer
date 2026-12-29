package com.vizvag.shieldvideo.playback

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import com.vizvag.shieldvideo.R
import com.vizvag.shieldvideo.ShieldVideoApp
import com.vizvag.shieldvideo.ui.iptv.buildIptvExoPlayer
import java.util.Formatter

/** The controls here are Media3's TV/D-pad controls, over an HDR-capable SurfaceView. */
class InternalVideoPlayerActivity : ComponentActivity() {
    private val app get() = application as ShieldVideoApp
    private val handler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var seekProgress: View
    private lateinit var seekTimeBar: DefaultTimeBar
    private lateinit var seekTimeLabel: TextView
    private val seekTimeText = StringBuilder()
    private val seekTimeFormatter = Formatter(seekTimeText)
    private var seekProgressUntil = 0L
    private val updateSeekProgress = object : Runnable {
        override fun run() {
            val exo = player ?: return
            val remaining = seekProgressUntil - SystemClock.uptimeMillis()
            if (remaining <= 0L || playerView.isControllerFullyVisible || exo.playerError != null) {
                seekProgress.visibility = View.GONE
                return
            }

            val duration = exo.duration
            val position = exo.currentPosition
            seekTimeBar.setDuration(duration)
            seekTimeBar.setPosition(position)
            seekTimeBar.setBufferedPosition(exo.bufferedPosition)
            val elapsed = Util.getStringForTime(seekTimeText, seekTimeFormatter, position)
            seekTimeLabel.text = if (duration > 0) {
                val total = Util.getStringForTime(seekTimeText, seekTimeFormatter, duration)
                getString(R.string.internal_video_seek_time, elapsed, total)
            } else {
                elapsed
            }
            seekProgress.visibility = View.VISIBLE
            handler.postDelayed(this, minOf(remaining, 250L))
        }
    }
    private var handingOff = false
    private var ownsProxy = false
    private var videoPath = ""
    private var videoTitle = ""
    private var source = Uri.EMPTY
    private val progressTick = object : Runnable {
        override fun run() {
            saveProgress()
            handler.postDelayed(this, 5_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        source = intent.data ?: run { finish(); return }
        videoPath = intent.getStringExtra("video_path").orEmpty()
        videoTitle = intent.getStringExtra("video_title").orEmpty()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val root = FrameLayout(this)
        playerView = layoutInflater.inflate(R.layout.iptv_player_view_surface, root, false) as PlayerView
        playerView.useController = true
        playerView.controllerShowTimeoutMs = 5_000
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        seekProgress = layoutInflater.inflate(R.layout.internal_video_seek_progress, root, false)
        seekTimeBar = seekProgress.findViewById(R.id.seek_time_bar)
        seekTimeLabel = seekProgress.findViewById(R.id.seek_time_label)
        root.addView(seekProgress)
        val filename = videoPath.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
            .ifBlank { source.lastPathSegment.orEmpty().ifBlank { videoTitle } }
        val pausedFilename = (layoutInflater.inflate(R.layout.internal_video_paused_filename, root, false) as TextView)
            .apply { text = filename }
        root.addView(pausedFilename)
        setContentView(root)
        val proxy = app.localMediaProxy
        ownsProxy = proxy.activeHttpUri() == source
        val location = if (ownsProxy) proxy.activeLocation() else null
        val uri = if (ownsProxy) source.buildUpon().encodedAuthority("127.0.0.1:${source.port}").build() else source
        val settings = app.settingsRepository.load()
        val exo = buildIptvExoPlayer(this)
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !settings.internalVideoSubtitlesEnabled)
            .build()
        player = exo
        InternalVideoPlayback.player = exo
        InternalVideoPlayback.stopRequested = { finish() }
        playerView.player = exo
        app.resumeMonitor.start(
            path = videoPath, playerPackage = MediaPlayerLauncher.INTERNAL_PLAYER,
            playbackUri = source.toString(), title = videoTitle,
            share = location?.first, host = settings.host,
        )
        exo.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                if (!settings.internalVideoSubtitlesEnabled || tracks.isTypeSelected(C.TRACK_TYPE_TEXT)) return

                // A video can have supported subtitles without a default track.
                val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
                    ?: return
                val trackIndex = (0 until group.length).first { group.isTrackSupported(it) }
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
                    .build()
            }

            override fun onEvents(player: Player, events: Player.Events) {
                pausedFilename.isVisible = filename.isNotBlank() &&
                    !player.playWhenReady && player.playerError == null &&
                    (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
            }

            override fun onPlayerError(error: PlaybackException) {
                saveProgress(true)
                playerView.hideController()
                playerView.isFocusable = false
                playerView.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                val vlcButton = Button(this@InternalVideoPlayerActivity).apply {
                    id = View.generateViewId()
                    text = "Open in VLC"
                    setOnClickListener { openVlc() }
                }
                val backButton = Button(this@InternalVideoPlayerActivity).apply {
                    id = View.generateViewId()
                    text = "Back to browser"
                    setOnClickListener { finish() }
                }
                val message = LinearLayout(this@InternalVideoPlayerActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(40, 40, 40, 40)
                    setBackgroundColor(0xEE101016.toInt())
                    addView(TextView(context).apply {
                        text = "Unable to play this video\n${error.errorCodeName}\nYou can try VLC for this file."
                        setTextColor(android.graphics.Color.WHITE)
                        textSize = 20f
                    })
                    addView(vlcButton)
                    addView(backButton)
                }
                root.addView(message, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.CENTER))
                vlcButton.nextFocusDownId = backButton.id
                vlcButton.nextFocusForwardId = backButton.id
                backButton.nextFocusUpId = vlcButton.id
                vlcButton.requestFocus()
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    saveProgress(true)
                    playerView.showController()
                }
            }
        })
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.seekTo(savedInstanceState?.getLong("position") ?: intent.getLongExtra("video_position", 0L))
        exo.prepare()
        exo.play()
        playerView.requestFocus()
        handler.post(progressTick)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (playerView.isControllerFullyVisible) playerView.hideController() else finish()
            }
        })
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val seekCommand = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM
            KeyEvent.KEYCODE_DPAD_RIGHT -> Player.COMMAND_SEEK_FORWARD
            else -> return super.dispatchKeyEvent(event)
        }
        val exo = player
        if (exo != null &&
            (!playerView.isControllerFullyVisible || playerView.isFocused) &&
            exo.isCommandAvailable(seekCommand) && exo.playerError == null
        ) {
            // Android sends repeated key-down events while a direction is held.
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    exo.seekTo((exo.currentPosition - exo.seekForwardIncrement).coerceAtLeast(0L))
                } else {
                    exo.seekForward()
                }
            }
            if (seekProgress.visibility == View.VISIBLE ||
                (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0)
            ) {
                seekProgressUntil = SystemClock.uptimeMillis() + 2_000L
                handler.removeCallbacks(updateSeekProgress)
                updateSeekProgress.run()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun saveProgress(force: Boolean = false) {
        val exo = player ?: return
        if (exo.duration <= 0 || videoPath.isBlank()) return
        app.resumeMonitor.reportInternalProgress(videoPath, exo.currentPosition, exo.duration, force)
    }

    private fun openVlc() {
        val position = player?.currentPosition
        saveProgress(true)
        handingOff = true
        releasePlayer()
        val result = MediaPlayerLauncher(this).play(source, videoPath, videoTitle,
            MediaPlayerLauncher.VLC_PACKAGE, position) {
            app.resumeMonitor.start(videoPath, MediaPlayerLauncher.VLC_PACKAGE, source.toString(), videoTitle,
                app.localMediaProxy.activeLocation()?.first, app.settingsRepository.load().host)
        }
        if (result != PlayerLaunchResult.Success) {
            handingOff = false
            android.widget.Toast.makeText(this, "VLC could not be opened", android.widget.Toast.LENGTH_LONG).show()
        }
        finish()
    }

    private fun releasePlayer() {
        handler.removeCallbacks(progressTick)
        handler.removeCallbacks(updateSeekProgress)
        if (::playerView.isInitialized) playerView.player = null
        if (InternalVideoPlayback.player === player) {
            InternalVideoPlayback.player = null
            InternalVideoPlayback.stopRequested = null
        }
        player?.release()
        player = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("position", player?.currentPosition ?: 0L)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        saveProgress(true)
        if (!handingOff) app.resumeMonitor.endInternalPlayback()
        releasePlayer()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!handingOff && ownsProxy) LocalMediaProxyService.stop(this)
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        if (::playerView.isInitialized) releasePlayer()
        super.onDestroy()
    }
}

internal object InternalVideoPlayback {
    var player: ExoPlayer? = null
    var stopRequested: (() -> Unit)? = null
}
