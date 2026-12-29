package com.vizvag.shieldvideo.data.nas

import com.vizvag.shieldvideo.data.smb.SmbEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BrowsableFolderProbeTest {
    private fun file(name: String) = SmbEntry(name.substringAfterLast('/'), name, false)
    private fun dir(name: String) = SmbEntry(name.substringAfterLast('/'), name, true)

    @Test fun installerSubfoldersDoNotMakeApkFolderBrowsable() = runBlocking {
        val tree = mapOf(
            "APK" to listOf(file("APK/player.apk"), file("APK/player.msi"), dir("APK/Windows")),
            "APK/Windows" to listOf(file("APK/Windows/player.exe"), dir("APK/Windows/app"), dir("APK/Windows/runtime")),
            "APK/Windows/app" to listOf(file("APK/Windows/app/player.jar")),
            "APK/Windows/runtime" to listOf(dir("APK/Windows/runtime/bin")),
            "APK/Windows/runtime/bin" to listOf(file("APK/Windows/runtime/bin/java.dll")),
        )
        assertFalse(probeBrowsableFolder("APK") { tree[it] })
    }
    @Test fun nestedEpisodesIncompleteVideosAndArchivesRemainBrowsable() = runBlocking {
        for (name in listOf("episode.mkv", "episode.mkv.!qB", "episode.part01.rar")) {
            val tree = mapOf("Show" to listOf(dir("Show/Season")), "Show/Season" to listOf(file("Show/Season/$name")))
            assertTrue(probeBrowsableFolder("Show") { tree[it] })
        }
    }
    @Test fun unreadableAndUnverifiedDeepFoldersAreKept() = runBlocking {
        assertTrue(probeBrowsableFolder("offline") { null })
        assertTrue(probeBrowsableFolder("deep", depth = 8) { error("Depth limit should not list") })
        assertFalse(probeBrowsableFolder("empty") { emptyList() })
    }
}
