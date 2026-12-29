package com.vizvag.shieldvideo.music.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.vizvag.shieldvideo.ShieldVideoApp
import com.vizvag.shieldvideo.data.settings.ConnectionMode
import com.vizvag.shieldvideo.ui.notice.AppNoticeBus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class MusicDownloadProgress(
    val active: Boolean = false,
    val total: Int = 0,
    val completed: Int = 0,
    val failed: Int = 0,
    val currentFile: String = "",
    val bytes: Long = 0,
    val totalBytes: Long? = null,
    val lastError: String? = null,
    val summary: String = "No downloads yet",
) {
    val fileFraction: Float? get() = totalBytes?.takeIf { it > 0 }
        ?.let { (bytes.toDouble() / it).toFloat().coerceIn(0f, 1f) }
    val overallFraction: Float get() = if (total > 0)
        ((completed + failed + if (active) (fileFraction ?: 0f) else 0f) / total).coerceIn(0f, 1f) else 0f
}

/** The service owns queue and lifecycle; progress survives leaving the Music screen. */
class MusicDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pending = ArrayDeque<String>()
    private var currentPath: String? = null
    private var workerJob: Job? = null
    private var latestStartId = 0
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Music downloads", NotificationManager.IMPORTANCE_LOW))
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val paths = intent?.getStringArrayListExtra(EXTRA_PATHS).orEmpty()
            .filter { it != currentPath && it !in pending }.distinct()
        if (paths.isEmpty()) { if (workerJob?.isActive != true) stopSelf(startId); return START_NOT_STICKY }
        val alreadyRunning = workerJob?.isActive == true
        pending.addAll(paths)
        if (alreadyRunning) progressState.update { it.copy(total = it.total + paths.size) }
        else progressState.value = MusicDownloadProgress(active = true, total = paths.size, summary = "Starting download")
        val notification = notification("Starting download", true)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIF_ID, notification)
        if (!alreadyRunning) workerJob = scope.launch { drainQueue() }
        return START_NOT_STICKY
    }
    private suspend fun drainQueue() {
        val app = ShieldVideoApp.instance
        while (pending.isNotEmpty()) {
            val path = pending.removeFirst()
            currentPath = path
            val filename = MusicDownloadStore.displayNameFor(path)
            progressState.update { it.copy(currentFile = filename, bytes = 0, totalBytes = null, summary = "Downloading") }
            var lastUpdate = 0L
            val callback: (Long, Long?) -> Unit = { bytes, total ->
                val now = SystemClock.elapsedRealtime()
                if (progressState.value.active && (bytes == 0L || now - lastUpdate >= 200 || bytes == total)) {
                    lastUpdate = now
                    progressState.update { if (it.active) it.copy(bytes = bytes, totalBytes = total) else it }
                    updateNotification()
                }
            }
            updateNotification()
            try {
                val settings = app.settingsRepository.load()
                MusicDownloadStore.downloadNasFile(
                    context = applicationContext, api = app.musicModule.synologyApiClient,
                    nasPath = path, onProgress = callback,
                    smbSettings = settings.takeIf { it.connectionMode == ConnectionMode.SMB3 },
                )
                progressState.update { it.copy(completed = it.completed + 1) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val reason = when {
                    error is java.net.SocketTimeoutException -> "NAS connection timed out"
                    error is java.net.ConnectException -> "Cannot connect to NAS"
                    error.javaClass.simpleName.contains("SMB") -> "NAS access denied or SMB transfer failed"
                    error is java.io.IOException && error.message?.startsWith("NAS returned") == true -> error.message!!
                    error is java.io.IOException && error.message?.startsWith("Download interrupted") == true -> error.message!!
                    else -> "Transfer or device storage failed (${error.javaClass.simpleName})"
                }
                progressState.update { it.copy(failed = it.failed + 1, lastError = "$filename: $reason") }
                android.util.Log.w("MusicDownloadService", "Music transfer failed (${error.javaClass.simpleName})")
            }
            currentPath = null
        }
        val result = progressState.value
        val location = if (Build.VERSION.SDK_INT >= 29) "Music/Pallas" else "device Music folder"
        val summary = if (result.failed == 0) "Saved ${result.completed} track(s) to $location"
            else "Saved ${result.completed}; ${result.failed} failed"
        progressState.update { it.copy(active = false, summary = summary) }
        if (result.failed > 0) AppNoticeBus.error(summary, title = "Music downloads")
        else AppNoticeBus.success(summary, title = "Music downloads")
        stopForeground(STOP_FOREGROUND_DETACH)
        nm.notify(NOTIF_ID, notification(summary, false))
        stopSelf(latestStartId)
    }
    private fun notification(text: String, ongoing: Boolean) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Music downloads")
        .setContentText(text).setOngoing(ongoing).setSilent(true)
        .apply {
            if (ongoing) setProgress(100, (progressState.value.overallFraction * 100).toInt(),
                progressState.value.totalBytes == null)
        }.build()
    private fun updateNotification() {
        val p = progressState.value
        val percent = p.fileFraction?.let { " - ${(it * 100).toInt()}%" }.orEmpty()
        nm.notify(NOTIF_ID, notification("${p.completed + p.failed + 1}/${p.total}: ${p.currentFile}$percent", true))
    }
    override fun onDestroy() {
        scope.cancel()
        pending.clear()
        progressState.update { if (it.active) it.copy(active = false, summary = "Downloads stopped") else it }
        super.onDestroy()
    }
    companion object {
        private const val CHANNEL_ID = "music_download"
        private const val NOTIF_ID = 5300
        private const val EXTRA_PATHS = "paths"
        private val progressState = MutableStateFlow(MusicDownloadProgress())
        internal val progress = progressState.asStateFlow()
        fun enqueue(context: Context, paths: List<String>) {
            val unique = paths.map { it.replace('\\', '/').trim() }.filter { it.isNotBlank() }.distinct()
            if (unique.isEmpty()) return
            val intent = Intent(context, MusicDownloadService::class.java)
                .putStringArrayListExtra(EXTRA_PATHS, ArrayList(unique))
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
        fun cancel(context: Context) { context.stopService(Intent(context, MusicDownloadService::class.java)) }
    }
}
