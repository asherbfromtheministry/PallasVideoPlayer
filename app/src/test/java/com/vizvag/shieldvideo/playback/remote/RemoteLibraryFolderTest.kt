package com.vizvag.shieldvideo.playback.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLibraryFolderTest {
    @Test
    fun matchesDownloadWithOrWithoutLeadingSlash() {
        val folder = RemoteLibraryFolder("/download", emptyList(), flatView = false, items = emptyList())

        assertTrue(folder.matches("download", emptyList(), false))
        assertTrue(folder.matches("/Download", emptyList(), false))
        assertFalse(folder.matches("video", emptyList(), false))
        assertFalse(folder.matches("download", listOf("APK"), false))
        assertFalse(folder.matches("download", emptyList(), true))
    }
}
