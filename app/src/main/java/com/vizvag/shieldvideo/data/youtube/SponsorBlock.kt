package com.vizvag.shieldvideo.data.youtube

import com.google.gson.Gson
import java.io.IOException
import java.io.Reader
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

enum class SponsorBlockCategory(val id: String, val label: String) {
    Sponsor("sponsor", "Sponsors"),
    SelfPromotion("selfpromo", "Self-promotion"),
    Interaction("interaction", "Subscribe and like reminders"),
    Intro("intro", "Intros and intermissions"),
    Outro("outro", "Outros and end credits"),
    Preview("preview", "Previews and recaps"),
    Filler("filler", "Filler and jokes"),
    NonMusic("music_offtopic", "Non-music sections");

    companion object {
        fun fromIds(ids: Collection<String>): Set<SponsorBlockCategory> =
            entries.filterTo(mutableSetOf()) { it.id in ids }
    }
}

internal data class SponsorBlockSegment(val startMs: Long, val endMs: Long, val videoDurationMs: Long)

internal object SponsorBlock {
    private val http = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
    private val gson = Gson()

    suspend fun segments(videoId: String, categories: Set<SponsorBlockCategory>): List<SponsorBlockSegment> {
        if (videoId.isBlank() || categories.isEmpty()) return emptyList()
        // The API groups multiple videos by a four-character SHA-256 prefix.
        val prefix = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
            .take(2).joinToString("") { "%02x".format(it) }
        val url = "https://sponsor.ajay.app/api/skipSegments/".toHttpUrl().newBuilder()
            .addPathSegment(prefix)
            .addQueryParameter("actionType", "skip")
            .apply { categories.forEach { addQueryParameter("category", it.id) } }
            .build()
        val request = Request.Builder().url(url).header("User-Agent", "PallasVideoPlayer").build()
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resume(emptyList())

                override fun onResponse(call: Call, response: Response) {
                    val segments = runCatching {
                        response.use {
                            if (!it.isSuccessful) return@use emptyList()
                            val reader = it.body?.charStream() ?: return@use emptyList()
                            decodeSegments(reader, videoId, categories)
                        }
                    }.getOrDefault(emptyList())
                    continuation.resume(segments)
                }
            })
        }
    }

    internal fun decodeSegments(
        json: Reader,
        videoId: String,
        categories: Set<SponsorBlockCategory>,
    ): List<SponsorBlockSegment> {
        val categoryIds = categories.map { it.id }.toSet()
        val videos = gson.fromJson(json, Array<VideoSegments>::class.java).orEmpty()
        return videos.asSequence().filterNotNull().filter { it.videoID == videoId }
            .flatMap { it.segments.orEmpty().asSequence().filterNotNull() }
            .filter { it.actionType == "skip" && it.category in categoryIds }
            .mapNotNull { item ->
                val times = item.segment ?: return@mapNotNull null
                val start = times.getOrNull(0) ?: return@mapNotNull null
                val end = times.getOrNull(1) ?: return@mapNotNull null
                if (!start.isFinite() || !end.isFinite() || start < 0 || end <= start) return@mapNotNull null
                val duration = item.videoDuration?.takeIf { it.isFinite() && it > 0 } ?: 0.0
                SponsorBlockSegment(
                    startMs = (start * 1000).toLong(),
                    endMs = ceil(end * 1000).toLong(),
                    videoDurationMs = (duration * 1000).roundToLong(),
                )
            }
            .sortedBy { it.startMs }
            .toList()
    }

    fun skipTarget(segments: List<SponsorBlockSegment>, positionMs: Long, durationMs: Long): Long? {
        if (positionMs >= durationMs) return null
        var target = positionMs
        for (segment in segments) {
            if (segment.startMs > target) break
            if (segment.videoDurationMs > 0 && abs(segment.videoDurationMs - durationMs) > 1_000) continue
            if (segment.endMs - durationMs > 1_000) continue
            target = maxOf(target, segment.endMs.coerceAtMost(durationMs))
        }
        return target.takeIf { it > positionMs }
    }

    private data class VideoSegments(val videoID: String?, val segments: List<ApiSegment?>?)
    private data class ApiSegment(
        val category: String?,
        val actionType: String?,
        val segment: List<Double?>?,
        val videoDuration: Double?,
    )
}
