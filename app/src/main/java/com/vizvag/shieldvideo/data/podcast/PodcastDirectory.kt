package com.vizvag.shieldvideo.data.podcast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Public Apple podcast directory; playback uses the publisher's RSS feed. */
object PodcastDirectory {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    fun feedShow(feedUrl: String, title: String = "", imageUrl: String = "", genres: List<String> = emptyList()): PodcastShow {
        val feed = feedUrl.trim()
        require(feed.toHttpUrlOrNull() != null) { "Enter a valid http or https RSS feed address" }
        return PodcastShow(
            id = UUID.nameUUIDFromBytes(feed.lowercase().toByteArray(Charsets.UTF_8)).toString(),
            title = title.ifBlank { feed },
            feedUrl = feed,
            imageUrl = imageUrl,
            genres = genres,
        )
    }

    suspend fun search(query: String): List<PodcastShow> = withContext(Dispatchers.IO) {
        val term = query.trim()
        require(term.isNotBlank()) { "Enter a podcast name or RSS feed address" }
        if (term.startsWith("https://", true) || term.startsWith("http://", true)) {
            return@withContext listOf(feedShow(term))
        }
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", term)
            .addQueryParameter("media", "podcast")
            .addQueryParameter("entity", "podcast")
            .addQueryParameter("country", "gb")
            .addQueryParameter("limit", "30")
            .build()
        val body = try { client.newCall(Request.Builder().url(url).header("User-Agent", "PallasVideoPlayer/2.5 (Podcast search)").header("Accept", "application/json").build()).execute().use { response ->
            check(response.isSuccessful) {
                if (response.code == 429) "Podcast search is busy. Please try again shortly."
                else "Podcast search failed (${response.code})"
            }
            response.body?.string() ?: error("Empty search response")
        }
        } catch (e: Exception) {
            return@withContext searchGpodder(term)
        }
        val results = JSONObject(body).optJSONArray("results") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val feed = item.optString("feedUrl").trim()
                if (feed.toHttpUrlOrNull() == null) continue
                val categories = item.optJSONArray("genres")
                val genres = buildList {
                    if (categories != null) for (g in 0 until categories.length()) {
                        categories.optString(g).takeIf { it.isNotBlank() && it != "Podcasts" }?.let { add(it) }
                    }
                }
                add(feedShow(feed, item.optString("collectionName"), "", genres))
            }
        }.distinctBy { it.id }
    }

    private fun searchGpodder(term: String): List<PodcastShow> {
        val url = "https://gpodder.net/search.json".toHttpUrl().newBuilder()
            .addQueryParameter("q", term).build()
        val body = client.newCall(Request.Builder().url(url)
            .header("User-Agent", "PallasVideoPlayer/2.5 (Podcast search)")
            .header("Accept", "application/json").build()).execute().use { response ->
            check(response.isSuccessful) { "Podcast search is unavailable. Try again or use an RSS feed address." }
            response.body?.string() ?: error("Empty search response")
        }
        val results = JSONArray(body)
        return buildList {
            for (i in 0 until minOf(results.length(), 30)) {
                val item = results.optJSONObject(i) ?: continue
                val feed = item.optString("url").trim()
                if (feed.toHttpUrlOrNull() != null) add(feedShow(feed, item.optString("title")))
            }
        }.distinctBy { it.id }
    }}