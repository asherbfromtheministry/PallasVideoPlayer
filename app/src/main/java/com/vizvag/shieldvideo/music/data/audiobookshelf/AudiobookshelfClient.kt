package com.vizvag.shieldvideo.music.data.audiobookshelf

import com.vizvag.shieldvideo.data.settings.AppSettings
import com.vizvag.shieldvideo.music.data.local.AlbumEntity
import com.vizvag.shieldvideo.music.data.local.ArtistEntity
import com.vizvag.shieldvideo.music.data.local.TrackEntity
import com.vizvag.shieldvideo.music.data.metadata.ParsedTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Reads Audiobookshelf's prepared book metadata while NAS playback remains path based. */
class AudiobookshelfClient(
    private val http: OkHttpClient,
) {
    suspend fun fetchTracks(
        settings: AppSettings,
        onProgress: (fetched: Int, total: Int) -> Unit = { _, _ -> },
    ): List<ParsedTrack> = withContext(Dispatchers.IO) {
        val baseUrl = settings.audiobookshelfUrl.trim().trimEnd('/')
        val apiKey = settings.audiobookshelfApiKey.trim()
        val libraryId = settings.audiobookshelfLibraryId.trim()
        require(baseUrl.isNotBlank() && apiKey.isNotBlank() && libraryId.isNotBlank()) {
            "Audiobookshelf connection is incomplete"
        }

        val listing = getJson(
            "$baseUrl/api/libraries/$libraryId/items?limit=0&page=0&minified=1",
            apiKey,
        )
        val summaries = listing.optJSONArray("results") ?: JSONArray()
        val ids = buildList {
            for (i in 0 until summaries.length()) {
                summaries.optJSONObject(i)?.optString("id")
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::add)
            }
        }
        if (ids.isEmpty()) return@withContext emptyList()

        val targetRoot = AppSettings.normalizeAudiobookPaths(settings.audiobookPaths).first()
        val parsed = mutableListOf<ParsedTrack>()
        ids.chunked(BATCH_SIZE).forEach { batch ->
            val payload = JSONObject().put("libraryItemIds", JSONArray(batch))
            val response = postJson("$baseUrl/api/items/batch/get", apiKey, payload)
            val items = response.optJSONArray("libraryItems") ?: JSONArray()
            for (i in 0 until items.length()) {
                items.optJSONObject(i)?.let { item ->
                    parsed += parseBook(item, targetRoot)
                }
            }
            onProgress(parsed.size, ids.size)
        }
        parsed
    }

    private fun parseBook(item: JSONObject, targetRoot: String): List<ParsedTrack> {
        val itemId = item.optString("id")
        val itemPath = item.optString("path").normalizePath()
        val relativeItemPath = item.optString("relPath").normalizePath().trimStart('/')
        val sourceRoot = when {
            relativeItemPath.isNotBlank() && itemPath.endsWith(relativeItemPath, ignoreCase = true) ->
                itemPath.dropLast(relativeItemPath.length).trimEnd('/')
            else -> "/audiobooks"
        }
        val mappedItemPath = mapPath(itemPath, sourceRoot, targetRoot)
        val media = item.optJSONObject("media") ?: return emptyList()
        val metadata = media.optJSONObject("metadata") ?: JSONObject()
        val bookTitle = metadata.optString("title").ifBlank {
            mappedItemPath.substringAfterLast('/').ifBlank { "Unknown book" }
        }
        val author = metadata.optString("authorName").ifBlank {
            metadata.optJSONArray("authors").namesJoined("name")
        }.ifBlank { "Unknown Author" }
        val narrator = metadata.optString("narratorName").ifBlank {
            metadata.optJSONArray("narrators").namesJoined("name")
        }.ifBlank { null }
        val series = metadata.optString("seriesName").ifBlank {
            metadata.optJSONArray("series").namesJoined("name")
        }.ifBlank { null }
        val genre = metadata.optJSONArray("genres")?.optString(0)?.ifBlank { null }
        val year = metadata.optString("publishedYear").toIntOrNull()
        val artistId = stableId("abs-author", author.lowercase())
        val albumId = stableId("abs-book", itemId.ifBlank { mappedItemPath.lowercase() })
        val artist = ArtistEntity(artistId, author, author.lowercase())
        val album = AlbumEntity(
            id = albumId,
            artistId = artistId,
            title = bookTitle,
            year = year,
            genre = genre,
            coverPath = "$mappedItemPath/folder.jpg",
            folderPath = mappedItemPath,
        )

        val audioFiles = media.optJSONArray("audioFiles") ?: JSONArray()
        return buildList {
            for (i in 0 until audioFiles.length()) {
                val audio = audioFiles.optJSONObject(i) ?: continue
                if (audio.optBoolean("exclude", false)) continue
                val fileMetadata = audio.optJSONObject("metadata") ?: JSONObject()
                val sourcePath = fileMetadata.optString("path").normalizePath()
                if (sourcePath.isBlank()) continue
                val nasPath = mapPath(sourcePath, sourceRoot, targetRoot)
                val tags = audio.optJSONObject("metaTags") ?: JSONObject()
                val trackNumber = audio.positiveInt("trackNumFromMeta")
                    ?: audio.positiveInt("trackNumFromFilename")
                    ?: audio.positiveInt("index")
                    ?: (i + 1)
                val title = tags.optString("tagTitle").ifBlank {
                    sourcePath.substringAfterLast('/').substringBeforeLast('.')
                }.ifBlank { bookTitle }
                val durationMs = (audio.optDouble("duration", 0.0) * 1000.0).toLong()
                val bitRate = audio.optLong("bitRate", 0L).takeIf { it > 0L }?.let {
                    if (it >= 1000L) (it / 1000L).toInt() else it.toInt()
                }
                val disc = audio.positiveInt("discNumFromMeta")
                    ?: audio.positiveInt("discNumFromFilename")
                val track = TrackEntity(
                    id = stableId("abs-file", "$itemId:$sourcePath"),
                    albumId = albumId,
                    artistId = artistId,
                    title = title,
                    artistName = author,
                    albumTitle = bookTitle,
                    albumArtist = author,
                    trackNumber = trackNumber,
                    discNumber = disc,
                    year = year,
                    genre = genre,
                    composer = narrator,
                    publisher = metadata.optString("publisher").ifBlank { null },
                    comment = metadata.optString("descriptionPlain").ifBlank { null },
                    grouping = series,
                    language = metadata.optString("language").ifBlank { null },
                    bitrateKbps = bitRate,
                    channels = audio.positiveInt("channels"),
                    codec = audio.optString("codec").ifBlank { null },
                    durationMs = durationMs,
                    nasPath = nasPath,
                    mimeType = audio.optString("mimeType").ifBlank { null },
                    fileSize = fileMetadata.optLong("size", 0L),
                    modifiedTime = item.optLong("mtimeMs", 0L),
                )
                add(ParsedTrack(track, artist, album))
            }
        }
    }

    private fun getJson(url: String, apiKey: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .get()
            .build()
        return executeJson(request)
    }

    private fun postJson(url: String, apiKey: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(request)
    }

    private fun executeJson(request: Request): JSONObject = http.newCall(request).execute().use { response ->
        val text = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            throw IllegalStateException("Audiobookshelf HTTP ${response.code}")
        }
        JSONObject(text)
    }

    private fun mapPath(path: String, sourceRoot: String, targetRoot: String): String {
        val normalizedPath = path.normalizePath()
        val normalizedSource = sourceRoot.normalizePath().trimEnd('/')
        val suffix = if (normalizedPath.startsWith(normalizedSource, ignoreCase = true)) {
            normalizedPath.drop(normalizedSource.length).trimStart('/')
        } else {
            normalizedPath.substringAfter('/').substringAfter('/')
        }
        return "/${targetRoot.trim('/')}/${suffix.trimStart('/')}".trimEnd('/')
    }

    private fun String.normalizePath(): String = replace('\\', '/').trimEnd('/')

    private fun JSONObject.positiveInt(name: String): Int? =
        optInt(name, 0).takeIf { it > 0 }

    private fun JSONArray?.namesJoined(field: String): String {
        val array = this ?: return ""
        return buildList {
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.optString(field)
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::add)
            }
        }.joinToString(", ")
    }

    private fun stableId(namespace: String, value: String): String =
        UUID.nameUUIDFromBytes("$namespace:$value".toByteArray()).toString()

    private companion object {
        const val BATCH_SIZE = 75
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
