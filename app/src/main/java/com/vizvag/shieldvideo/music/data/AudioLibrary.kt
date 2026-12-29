package com.vizvag.shieldvideo.music.data

import com.vizvag.shieldvideo.data.settings.AppSettings
import com.vizvag.shieldvideo.music.data.local.TrackEntity

enum class AudioLibrary(
    val route: String,
    val title: String,
    val rootPath: String,
) {
    Music(route = "music", title = "Music", rootPath = "/music"),
    Audiobooks(route = "audiobooks", title = "Audiobooks", rootPath = "/Audiobooks"),
    ;

    fun paths(settings: AppSettings): List<String> = when (this) {
        Music -> AppSettings.normalizeMusicPaths(settings.musicPaths)
        Audiobooks -> AppSettings.normalizeAudiobookPaths(settings.audiobookPaths)
    }

    fun containsPath(path: String, roots: List<String> = listOf(rootPath)): Boolean {
        val normalizedPath = "/${path.replace('\\', '/').trim('/')}"
        return roots.any { root ->
            val normalizedRoot = "/${root.replace('\\', '/').trim('/')}"
            normalizedPath.equals(normalizedRoot, ignoreCase = true) ||
                normalizedPath.startsWith("$normalizedRoot/", ignoreCase = true)
        }
    }

    fun contains(track: TrackEntity, roots: List<String> = listOf(rootPath)): Boolean =
        containsPath(track.nasPath, roots)
}
