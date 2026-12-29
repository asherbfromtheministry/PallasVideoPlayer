package com.vizvag.shieldvideo.playback

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Invokes [Mp4RemuxProcessService] and waits for a done marker.
 * If the remux/transform process is aborted by native code, we observe a missing/failed
 * marker and return false — the caller must not fall back to in-process MPEG4Writer.
 */
object IsolatedMp4Remux {
    private const val TAG = "IsolatedMp4Remux"
    private const val REMUX_PROCESS_SUFFIX = ":mp4remux"
    private const val DEFAULT_TIMEOUT_MS = 10 * 60 * 1000L
    private const val TRANSFORM_TIMEOUT_MS = 16 * 60 * 1000L
    private const val POLL_MS = 200L
    /** Allow cold-start of the remux process before treating "not alive" as failure. */
    private const val START_GRACE_POLLS = 40 // ~8s

    suspend fun remux(
        context: Context,
        source: File,
        output: File,
        mode: Mp4RemuxHelper.Mode = Mp4RemuxHelper.Mode.AUDIO_VIDEO,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): Boolean = runIsolated(
        context = context,
        source = source,
        output = output,
        mode = mode,
        engine = Mp4RemuxProcessService.Engine.REMUX,
        timeoutMs = timeoutMs,
        label = "remux",
    )

    /** Re-encode via Media3 Transformer in `:mp4remux` (never in the main app process). */
    suspend fun transform(
        context: Context,
        source: File,
        output: File,
        timeoutMs: Long = TRANSFORM_TIMEOUT_MS,
    ): Boolean = runIsolated(
        context = context,
        source = source,
        output = output,
        mode = Mp4RemuxHelper.Mode.AUDIO_VIDEO,
        engine = Mp4RemuxProcessService.Engine.TRANSFORM,
        timeoutMs = timeoutMs,
        label = "transform",
    )

    private suspend fun runIsolated(
        context: Context,
        source: File,
        output: File,
        mode: Mp4RemuxHelper.Mode,
        engine: Mp4RemuxProcessService.Engine,
        timeoutMs: Long,
        label: String,
    ): Boolean {
        if (!source.exists() || source.length() == 0L) return false
        val done = File(output.parentFile, "${output.name}.done")
        done.delete()
        output.delete()

        Mp4RemuxProcessService.start(context, source, output, done, mode, engine)

        val app = context.applicationContext
        val result = withTimeoutOrNull(timeoutMs) {
            var sawRemuxProcess = false
            var notAlivePolls = 0
            while (true) {
                if (done.exists()) {
                    val text = runCatching { done.readText().trim() }.getOrDefault("")
                    done.delete()
                    return@withTimeoutOrNull text == "ok" &&
                        output.exists() &&
                        output.length() > 0L
                }
                val alive = isRemuxProcessAlive(app)
                if (alive) {
                    sawRemuxProcess = true
                    notAlivePolls = 0
                } else if (sawRemuxProcess) {
                    Log.w(TAG, "Remux process died during $label (likely MPEG4Writer abort)")
                    return@withTimeoutOrNull false
                } else {
                    notAlivePolls++
                    if (notAlivePolls > START_GRACE_POLLS) {
                        Log.w(TAG, "Remux process never appeared for $label")
                        return@withTimeoutOrNull false
                    }
                }
                delay(POLL_MS)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }

        if (result != true) {
            done.delete()
            output.delete()
            Log.w(TAG, "Isolated $label unsuccessful for ${source.name} (${source.length()} bytes)")
        }
        return result == true
    }

    private fun isRemuxProcessAlive(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val packageName = context.packageName
        val target = "$packageName$REMUX_PROCESS_SUFFIX"
        @Suppress("DEPRECATION")
        return am.runningAppProcesses.orEmpty().any { it.processName == target }
    }
}
