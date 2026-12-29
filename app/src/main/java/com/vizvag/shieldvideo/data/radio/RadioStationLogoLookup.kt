package com.vizvag.shieldvideo.data.radio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Resolves a station logo URL from the community [Radio Browser](https://www.radio-browser.info)
 * directory (by stream URL, then by name). Used for user-added stations that have no bundled art.
 */
class RadioStationLogoLookup(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    suspend fun findLogoUrl(name: String, streamUrl: String): String? = withContext(Dispatchers.IO) {
        val trimmedUrl = streamUrl.trim()
        val trimmedName = name.trim()
        if (trimmedUrl.isBlank() && trimmedName.isBlank()) return@withContext null

        if (trimmedUrl.isNotBlank()) {
            findByStreamUrl(trimmedUrl)?.let { return@withContext it }
        }
        if (trimmedName.isNotBlank()) {
            findByName(trimmedName)?.let { return@withContext it }
        }
        null
    }

    private fun findByStreamUrl(streamUrl: String): String? {
        val encoded = URLEncoder.encode(streamUrl, Charsets.UTF_8.name())
        for (base in API_BASES) {
            val arr = getJsonArray("$base/json/stations/byurl?url=$encoded") ?: continue
            pickBestFavicon(arr)?.let { return it }
        }
        return null
    }

    private fun findByName(name: String): String? {
        val encoded = URLEncoder.encode(name, Charsets.UTF_8.name())
        for (base in API_BASES) {
            val arr = getJsonArray(
                "$base/json/stations/search?name=$encoded&hidebroken=true&order=votes&reverse=true&limit=8",
            ) ?: continue
            pickBestFavicon(arr, preferredName = name)?.let { return it }
        }
        return null
    }

    private fun pickBestFavicon(arr: JSONArray, preferredName: String? = null): String? {
        data class Hit(val favicon: String, val votes: Int, val nameScore: Int)

        val hits = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val favicon = normalizeLogoUrl(obj.optString("favicon")) ?: continue
                val votes = obj.optInt("votes", 0)
                val stationName = obj.optString("name").orEmpty()
                val nameScore = preferredName?.let { scoreNameMatch(it, stationName) } ?: 0
                if (preferredName != null && nameScore <= 0) continue
                add(Hit(favicon, votes, nameScore))
            }
        }
        if (hits.isEmpty()) return null
        return hits
            .sortedWith(
                compareByDescending<Hit> { it.nameScore }
                    .thenByDescending { it.votes }
                    .thenByDescending { qualityHint(it.favicon) },
            )
            .first()
            .favicon
    }

    private fun scoreNameMatch(query: String, candidate: String): Int {
        val q = query.trim().lowercase()
        val c = candidate.trim().lowercase()
        if (q.isBlank() || c.isBlank()) return 0
        if (c == q) return 100
        if (c.startsWith(q) || q.startsWith(c)) return 80
        if (c.contains(q) || q.contains(c)) return 50
        // Token overlap (e.g. "Capital FM" vs "Capital London")
        val qTokens = q.split(Regex("\\s+")).filter { it.length > 2 }.toSet()
        val cTokens = c.split(Regex("\\s+")).filter { it.length > 2 }.toSet()
        val overlap = qTokens.intersect(cTokens).size
        return if (overlap > 0) 20 + overlap * 10 else 0
    }

    /** Prefer real logo files over tiny site favicons. */
    private fun qualityHint(url: String): Int {
        val lower = url.lowercase()
        return when {
            lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                lower.endsWith(".webp") -> 3
            lower.contains("logo") -> 2
            lower.endsWith(".ico") || lower.contains("favicon") -> 0
            else -> 1
        }
    }

    private fun normalizeLogoUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isBlank()) return null
        val withScheme = when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://") || value.startsWith("https://") -> value
            else -> return null
        }
        val httpUrl = withScheme.toHttpUrlOrNull() ?: return null
        if (httpUrl.host.isBlank()) return null
        return httpUrl.toString()
    }

    private fun getJsonArray(url: String): JSONArray? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                JSONArray(body)
            }
        }.getOrNull()
    }

    companion object {
        private const val USER_AGENT = "PallasVideoPlayer/1.0 (radio logo lookup)"

        /** Known Radio Browser mirrors — try in order if one is down. */
        private val API_BASES = listOf(
            "https://de1.api.radio-browser.info",
            "https://nl1.api.radio-browser.info",
            "https://at1.api.radio-browser.info",
        )
    }
}
