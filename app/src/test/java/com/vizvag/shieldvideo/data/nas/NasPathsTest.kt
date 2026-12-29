package com.vizvag.shieldvideo.data.nas

import org.junit.Assert.assertEquals
import org.junit.Test

class NasPathsTest {

    @Test
    fun normalizesWindowsUncFolderWithoutServerSegment() {
        val raw = """\\nas.example\Audiobooks\A. Writer - Sample Book Unabridged Audiobook"""

        assertEquals(
            "/Audiobooks/A. Writer - Sample Book Unabridged Audiobook",
            NasPaths.normalizeFolderPath(raw),
        )
        assertEquals(
            "/Audiobooks/A. Writer - Sample Book Unabridged Audiobook",
            NasPaths.normalizeFolderPath("""\\\nas.example\Audiobooks\A. Writer - Sample Book Unabridged Audiobook"""),
        )
        assertEquals(
            "Audiobooks" to "A. Writer - Sample Book Unabridged Audiobook",
            NasPaths.parseFolderPath(raw),
        )
    }

    @Test
    fun preservesSynologySharePath() {
        assertEquals(
            "/Audiobooks/A. Writer",
            NasPaths.normalizeFolderPath("/Audiobooks/A. Writer/"),
        )
    }
}
