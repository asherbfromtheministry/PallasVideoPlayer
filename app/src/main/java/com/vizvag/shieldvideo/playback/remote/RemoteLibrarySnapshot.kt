package com.vizvag.shieldvideo.playback.remote

import com.vizvag.shieldvideo.data.smb.SmbEntry
import com.vizvag.shieldvideo.ui.browser.BrowseRoots
import com.vizvag.shieldvideo.ui.browser.FolderPreviewTile
import com.vizvag.shieldvideo.ui.browser.MediaCardItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class RemoteLibraryFolder(
    val share: String,
    val pathStack: List<String>,
    val flatView: Boolean,
    val items: List<MediaCardItem>,
    val enrichDone: Boolean = false,
    val ready: Boolean = true,
    val error: String? = null,
) {
    fun matches(share: String, pathStack: List<String>, flatView: Boolean): Boolean =
        BrowseRoots.equals(this.share, share) && this.pathStack == pathStack && this.flatView == flatView
}

/**
 * Live NAS-browser cards on the player TV — remotes read this instead of
 * hitting Trakt/TMDB themselves.
 */
object RemoteLibrarySnapshot {
    private val _folder = MutableStateFlow<RemoteLibraryFolder?>(null)
    val folder: StateFlow<RemoteLibraryFolder?> = _folder.asStateFlow()

    fun publish(
        share: String,
        pathStack: List<String>,
        flatView: Boolean,
        items: List<MediaCardItem>,
        enrichDone: Boolean,
        ready: Boolean = true,
        error: String? = null,
    ) {
        _folder.value = RemoteLibraryFolder(
            share = share,
            pathStack = pathStack,
            flatView = flatView,
            items = items,
            enrichDone = enrichDone,
            ready = ready,
            error = error,
        )
    }

    fun current(): RemoteLibraryFolder? = _folder.value

    fun toJson(folder: RemoteLibraryFolder): JSONObject = JSONObject()
        .put("share", folder.share)
        .put("path", folder.pathStack.joinToString("/"))
        .put("flat", folder.flatView)
        .put("enrichDone", folder.enrichDone)
        .put("ready", folder.ready)
        .put("error", folder.error)
        .put(
            "items",
            JSONArray().also { arr ->
                folder.items.forEach { arr.put(cardToJson(it)) }
            },
        )

    fun fromJson(obj: JSONObject): RemoteLibraryFolder {
        val arr = obj.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until arr.length()) {
                val card = arr.optJSONObject(i) ?: continue
                add(cardFromJson(card))
            }
        }
        val enrichDone = obj.optBoolean("enrichDone", items.isNotEmpty())
        return RemoteLibraryFolder(
            share = obj.optString("share"),
            pathStack = obj.optString("path").split('/').filter { it.isNotBlank() },
            flatView = obj.optBoolean("flat"),
            items = items,
            enrichDone = enrichDone,
            ready = obj.optBoolean("ready", items.isNotEmpty() || enrichDone),
            error = obj.optString("error").takeIf { it.isNotBlank() },
        )
    }

    private fun cardToJson(item: MediaCardItem): JSONObject = JSONObject()
        .put("name", item.entry.name)
        .put("path", item.entry.path)
        .put("isDirectory", item.entry.isDirectory)
        .put("size", item.entry.size)
        .put("allocationSize", item.entry.allocationSize)
        .put("fileAttributes", item.entry.fileAttributes)
        .put("containsIncompleteDownloads", item.entry.containsIncompleteDownloads)
        .put("downloadCheckedAtMs", item.entry.downloadCheckedAtMs)
        .put("displayTitle", item.displayTitle)
        .put("line1", item.line1)
        .put("line2", item.line2)
        .put("line3", item.line3)
        .put("fanartUrl", item.fanartUrl.orEmpty())
        .put("posterUrl", item.posterUrl.orEmpty())
        .put("overview", item.overview.orEmpty())
        .put("watched", item.watched)
        .put("resumePositionMs", item.resumePositionMs ?: -1L)
        .put("resumeProgress", item.resumeProgress?.toDouble() ?: -1.0)
        .put("resolutionLabel", item.resolutionLabel.orEmpty())
        .put("isHdr", item.isHdr)
        .put("fpsLabel", item.fpsLabel.orEmpty())
        .put("runtimeLabel", item.runtimeLabel.orEmpty())
        .put("season", item.season ?: -1)
        .put("episode", item.episode ?: -1)
        .put("episodeTitle", item.episodeTitle.orEmpty())
        .put("metadataCleared", item.metadataCleared)
        .put("folderVideoCount", item.folderVideoCount ?: -1)
        .put("folderWatchedCount", item.folderWatchedCount ?: -1)
        .put("folderInProgressCount", item.folderInProgressCount ?: -1)
        .put("folderSubfolderCount", item.folderSubfolderCount ?: -1)
        .put("metaKind", item.metaKind.orEmpty())
        .put("ratingLabel", item.ratingLabel.orEmpty())
        .put("genresLabel", item.genresLabel.orEmpty())
        .put("isMixedFolder", item.isMixedFolder)
        .put(
            "previewTiles",
            JSONArray().also { arr ->
                item.previewTiles.forEach { tile ->
                    arr.put(
                        JSONObject()
                            .put("title", tile.title)
                            .put("posterUrl", tile.posterUrl.orEmpty())
                            .put("path", tile.path),
                    )
                }
            },
        )

    private fun cardFromJson(obj: JSONObject): MediaCardItem {
        val tilesArr = obj.optJSONArray("previewTiles")
        val tiles = buildList {
            if (tilesArr != null) {
                for (i in 0 until tilesArr.length()) {
                    val t = tilesArr.optJSONObject(i) ?: continue
                    add(
                        FolderPreviewTile(
                            title = t.optString("title"),
                            posterUrl = t.optString("posterUrl").takeIf { it.isNotBlank() },
                            path = t.optString("path"),
                        ),
                    )
                }
            }
        }
        return MediaCardItem(
            entry = SmbEntry(
                name = obj.optString("name"),
                path = obj.optString("path"),
                isDirectory = obj.optBoolean("isDirectory"),
                size = obj.optLong("size"),
                allocationSize = obj.optLong("allocationSize", -1L).takeIf { it >= 0L },
                fileAttributes = obj.optLong("fileAttributes"),
                containsIncompleteDownloads = obj.optBoolean("containsIncompleteDownloads"),
                downloadCheckedAtMs = obj.optLong("downloadCheckedAtMs"),
            ),
            displayTitle = obj.optString("displayTitle"),
            line1 = obj.optString("line1"),
            line2 = obj.optString("line2"),
            line3 = obj.optString("line3"),
            fanartUrl = obj.optString("fanartUrl").takeIf { it.isNotBlank() },
            posterUrl = obj.optString("posterUrl").takeIf { it.isNotBlank() },
            overview = obj.optString("overview").takeIf { it.isNotBlank() },
            watched = obj.optBoolean("watched"),
            resumePositionMs = obj.optLong("resumePositionMs").takeIf { it >= 0L },
            resumeProgress = obj.optDouble("resumeProgress", -1.0).toFloat()
                .takeIf { it >= 0f },
            resolutionLabel = obj.optString("resolutionLabel").takeIf { it.isNotBlank() },
            isHdr = obj.optBoolean("isHdr"),
            fpsLabel = obj.optString("fpsLabel").takeIf { it.isNotBlank() },
            runtimeLabel = obj.optString("runtimeLabel").takeIf { it.isNotBlank() },
            season = obj.optInt("season", -1).takeIf { it >= 0 },
            episode = obj.optInt("episode", -1).takeIf { it >= 0 },
            episodeTitle = obj.optString("episodeTitle").takeIf { it.isNotBlank() },
            metadataCleared = obj.optBoolean("metadataCleared"),
            folderVideoCount = obj.optInt("folderVideoCount", -1).takeIf { it >= 0 },
            folderWatchedCount = obj.optInt("folderWatchedCount", -1).takeIf { it >= 0 },
            folderInProgressCount = obj.optInt("folderInProgressCount", -1).takeIf { it >= 0 },
            folderSubfolderCount = obj.optInt("folderSubfolderCount", -1).takeIf { it >= 0 },
            metaKind = obj.optString("metaKind").takeIf { it.isNotBlank() },
            ratingLabel = obj.optString("ratingLabel").takeIf { it.isNotBlank() },
            genresLabel = obj.optString("genresLabel").takeIf { it.isNotBlank() },
            isMixedFolder = obj.optBoolean("isMixedFolder"),
            previewTiles = tiles,
        )
    }
}
