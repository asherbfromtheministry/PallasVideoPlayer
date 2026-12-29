package com.vizvag.shieldvideo.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.io.FileOutputStream
import androidx.core.app.NotificationCompat
import com.vizvag.shieldvideo.data.iptv.IptvRecording
import com.vizvag.shieldvideo.data.iptv.IptvRecordingStatus
import com.vizvag.shieldvideo.data.iptv.IptvRecordingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Records the transport stream to a temporary file, remuxes/transcodes to MP4 when possible,
 * then moves it to the configured local document tree or NAS folder.
 */
class IptvRecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val cancelRequests = ConcurrentHashMap.newKeySet<String>()
    private var recordingWakeLock: PowerManager.WakeLock? = null
    private var wakeLockUntilMs = 0L
    /** Recordings asked to stop early — the capture loop exits and the file is still saved. */
    private val finishRequests = ConcurrentHashMap.newKeySet<String>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val id = intent.getStringExtra(EXTRA_ID)
                if (id == null) {
                    cancelRequests.addAll(jobs.keys)
                    jobs.values.forEach { it.cancel() }
                    jobs.clear()
                } else {
                    cancelRequests.add(id)
                    jobs.remove(id)?.cancel()
                }
                stopIfIdle()
                return if (jobs.isEmpty()) START_NOT_STICKY else START_STICKY
            }
            ACTION_FINISH -> {
                // Stop capturing but keep everything recorded so far: the loop exits,
                // the file is remuxed and saved to the configured destination.
                val id = intent.getStringExtra(EXTRA_ID) ?: return START_NOT_STICKY
                finishRequests.add(id)
                // Clear ● REC in the guide immediately — remux/save can take a while.
                markSaving(IptvRecordingStore(this), id)
                return if (jobs.isEmpty()) START_NOT_STICKY else START_STICKY
            }
            ACTION_START -> {
                val store = IptvRecordingStore(this)
                val recordingId = intent.getStringExtra(EXTRA_ID)
                val recording = store.list().firstOrNull { it.id == recordingId }
                if (recording != null && recording.status in setOf(
                        IptvRecordingStatus.SCHEDULED,
                        IptvRecordingStatus.RECORDING,
                        IptvRecordingStatus.SAVING,
                    )) startRecording(store, recording)
            }
            null -> {
                // Android restarts a sticky service without the original Intent.
                val store = IptvRecordingStore(this)
                store.list().filter {
                    it.status == IptvRecordingStatus.RECORDING ||
                        it.status == IptvRecordingStatus.SAVING
                }.forEach { startRecording(store, it) }
            }
        }
        if (jobs.isEmpty()) stopIfIdle()
        return if (jobs.isEmpty()) START_NOT_STICKY else START_STICKY
    }

    private fun startRecording(store: IptvRecordingStore, recording: IptvRecording) {
        if (jobs.containsKey(recording.id)) return
        startInForeground(recording.title)
        if (recordingWakeLock == null) {
            recordingWakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Pallas:IPTVRecording")
                .apply { setReferenceCounted(false) }
        }
        // Bound the lock to recording plus packaging time, and extend for overlaps.
        wakeLockUntilMs = maxOf(wakeLockUntilMs, recording.stopMs + 30 * 60_000L)
        recordingWakeLock?.acquire((wakeLockUntilMs - System.currentTimeMillis()).coerceAtLeast(60_000L))
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            try {
                record(store, recording)
            } finally {
                jobs.remove(recording.id)
                stopIfIdle()
            }
        }
        jobs[recording.id] = launched
        launched.start()
    }

    private fun markSaving(store: IptvRecordingStore, recordingId: String) {
        val current = store.list().firstOrNull { it.id == recordingId } ?: return
        if (current.status != IptvRecordingStatus.RECORDING &&
            current.status != IptvRecordingStatus.SCHEDULED
        ) {
            return
        }
        val now = System.currentTimeMillis()
        store.upsert(
            current.copy(
                status = IptvRecordingStatus.SAVING,
                stopMs = minOf(current.stopMs, now),
                error = "Saving…",
            )
        )
    }

    private suspend fun record(store: IptvRecordingStore, recording: IptvRecording) {
        val workDir = File(filesDir, "iptv_recordings").also { it.mkdirs() }
        val transportStream = File(workDir, "${recording.id}.ts")
        // Recover captures made by older versions before switching to durable storage.
        val legacyCapture = File(cacheDir, "iptv_recordings/${recording.id}.ts")
        if (!transportStream.exists() && legacyCapture.exists()) {
            legacyCapture.copyTo(transportStream)
            legacyCapture.delete()
        }
        store.upsert(
            recording.copy(
                status = IptvRecordingStatus.RECORDING,
                localPath = null,
                error = null
            )
        )
        try {
            val waitMs = recording.startMs - System.currentTimeMillis()
            if (waitMs > 0) delay(waitMs)
            // Re-read in case finish was requested while waiting to start.
            val active = store.list().firstOrNull { it.id == recording.id } ?: recording
            val stopAtMs = active.stopMs
            if (recording.status != IptvRecordingStatus.SAVING && System.currentTimeMillis() < stopAtMs) {
                val request = Request.Builder()
                    .url(recording.streamUrl)
                    .header("User-Agent", "PallasVideoPlayer/1.6")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty body")
                    body.byteStream().use { input ->
                        FileOutputStream(transportStream, true).buffered(256 * 1024).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (currentCoroutineContext().isActive) {
                                if (System.currentTimeMillis() >= stopAtMs) break
                                if (finishRequests.remove(recording.id)) break
                                // Also honour a mid-capture SAVING mark from ACTION_FINISH.
                                val latest = store.list().firstOrNull { it.id == recording.id }
                                if (latest?.status == IptvRecordingStatus.SAVING) break
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                }
            }
            if (transportStream.length() == 0L) throw IllegalStateException("Stream returned no data")

            store.upsert(
                (store.list().firstOrNull { it.id == recording.id } ?: recording).copy(
                    status = IptvRecordingStatus.SAVING,
                    stopMs = minOf(stopAtMs, System.currentTimeMillis()),
                    error = "Packaging MP4…",
                )
            )

            val mp4 = File(workDir, "${recording.id}.mp4")
            val completedFile = convertToMp4(transportStream, mp4)
            val outputName = recordingFileName(
                store.list().firstOrNull { it.id == recording.id } ?: recording,
                completedFile.extension
            )
            val outputLocation = RecordingDestination.save(this, completedFile, outputName)
            store.upsert(
                (store.list().firstOrNull { it.id == recording.id } ?: recording).copy(
                    status = IptvRecordingStatus.COMPLETED,
                    localPath = outputLocation,
                    error = null
                )
            )
            transportStream.delete()
            if (completedFile != transportStream) completedFile.delete()
        } catch (cancelled: CancellationException) {
            // Explicit cancellation discards the capture. Service destruction must
            // leave it intact for Android's sticky-service restart to resume/save.
            if (cancelRequests.remove(recording.id)) {
                transportStream.delete()
                store.upsert(recording.copy(status = IptvRecordingStatus.CANCELLED, error = null))
            }
            throw cancelled
        } catch (e: Exception) {
            // Preserve captured bytes for recovery if the stream or destination fails.
            store.upsert(
                recording.copy(
                    status = IptvRecordingStatus.FAILED,
                    localPath = transportStream.takeIf { it.length() > 0L }?.absolutePath,
                    error = e.message ?: "Recording failed"
                )
            )
        }
    }

    /**
     * Capture is always a temp .ts (cheap while recording).
     * Packaging uses Media3 [InAppMuxer] (no framework MPEG4Writer / SIGABRT).
     * Prefer Transformer transmux — MediaExtractor often lacks HEVC csd-0 on IPTV TS,
     * which breaks fast remux. Remux remains a fallback for simpler / audio-only captures.
     */
    private suspend fun convertToMp4(transportStream: File, mp4: File): File {
        mp4.delete()
        storeStatusMessage(transportStream, "Packaging to MP4…")
        if (IsolatedMp4Remux.transform(this, transportStream, mp4)) {
            return mp4
        }
        mp4.delete()
        if (IsolatedMp4Remux.remux(this, transportStream, mp4, Mp4RemuxHelper.Mode.AUDIO_VIDEO)) {
            return mp4
        }
        mp4.delete()
        if (IsolatedMp4Remux.remux(this, transportStream, mp4, Mp4RemuxHelper.Mode.VIDEO_ONLY)) {
            return mp4
        }
        mp4.delete()
        // A playable original is preferable to deleting the entire recording.
        return transportStream
    }

    private fun storeStatusMessage(transportStream: File, message: String) {
        // Best-effort UI hint while packaging; ignore if the recording row is gone.
        runCatching {
            val store = IptvRecordingStore(this)
            val id = transportStream.nameWithoutExtension
            val current = store.list().firstOrNull { it.id == id } ?: return
            store.upsert(current.copy(status = IptvRecordingStatus.SAVING, error = message))
        }
    }

    private fun stopIfIdle() {
        if (jobs.isEmpty()) {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun recordingFileName(recording: IptvRecording, extension: String): String {
        val date = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US)
            .format(Date(recording.startMs))
        val channel = RecordingDestination.safeFilePart(recording.channelName)
        val title = RecordingDestination.safeFilePart(recording.title)
            .takeUnless { it.equals(channel, ignoreCase = true) || it.isBlank() }
        return buildString {
            append(date)
            append(" - ")
            append(channel.ifBlank { "IPTV" })
            if (title != null) {
                append(" - ")
                append(title)
            }
            append('.')
            append(extension)
        }
    }

    private fun startInForeground(title: String) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "IPTV recording", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Recording")
            .setContentText(title)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun releaseWakeLock() {
        recordingWakeLock?.let { if (it.isHeld) it.release() }
        recordingWakeLock = null
        wakeLockUntilMs = 0L
    }

    override fun onDestroy() {
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "IptvRecording"
        private const val CHANNEL_ID = "iptv_recording"
        private const val NOTIF_ID = 4402
        const val ACTION_START = "com.vizvag.shieldvideo.iptv.RECORD_START"
        const val ACTION_STOP = "com.vizvag.shieldvideo.iptv.RECORD_STOP"
        const val ACTION_FINISH = "com.vizvag.shieldvideo.iptv.RECORD_FINISH"
        const val EXTRA_ID = "recording_id"

        fun start(context: Context, recordingId: String) {
            val intent = Intent(context, IptvRecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ID, recordingId)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, IptvRecordingService::class.java).apply { action = ACTION_STOP }
            )
        }

        /** Ends [recordingId] now; the captured portion is remuxed and saved. */
        fun finish(context: Context, recordingId: String) {
            context.startService(
                Intent(context, IptvRecordingService::class.java).apply {
                    action = ACTION_FINISH
                    putExtra(EXTRA_ID, recordingId)
                }
            )
        }
    }
}
