package com.vizvag.shieldvideo.data.nas

import com.vizvag.shieldvideo.data.smb.SmbEntry
import org.junit.Assert.*
import org.junit.Test

class IncompleteDownloadsTest {
    @Test fun sparseWarningRequiresSubstantialMissingStorage() {
        assertTrue(NasPaths.hasSparseDownloadHoles(0x220, 1_509_376_920, 154_402_816))
        assertFalse(NasPaths.hasSparseDownloadHoles(0x220, 1_509_376_920, 1_509_376_920))
        assertFalse(NasPaths.hasSparseDownloadHoles(0x220, 100_000_000, 99_999_000))
        assertFalse(NasPaths.hasSparseDownloadHoles(0xa20, 100_000_000, 10_000_000))
        assertFalse(NasPaths.hasSparseDownloadHoles(0x20, 100_000_000, 10_000_000))
        assertFalse(NasPaths.hasSparseDownloadHoles(0x220, 100_000_000, null))
    }
    @Test fun incompleteVideoNamesStayVisibleAndWarn() {
        for (suffix in listOf(".!qB", ".!QB", ".part", ".partial", ".crdownload", ".!ut")) {
            val name = "Episode.mkv$suffix"
            assertTrue(NasPaths.isVideoFile(name))
            assertTrue(SmbEntry(name, name, false).possiblyIncomplete)
            assertEquals("Episode.mkv", NasPaths.downloadMediaName(name))
        }
        assertFalse(SmbEntry("Episode.mkv", "Episode.mkv", false).possiblyIncomplete)
        assertFalse(SmbEntry("Show.part", "Show.part", true).possiblyIncomplete)
    }
    @Test fun folderWarningsDoNotClaimTorrentVerification() {
        val entry = SmbEntry("Show", "Show", true, containsIncompleteDownloads = true)
        assertTrue(entry.possiblyIncomplete)
        assertTrue(entry.downloadWarning.contains("possibly incomplete"))
    }
    @Test fun staleArtworkCannotEraseARecentFolderDownloadCheck() {
        val plain = SmbEntry("Show", "Show", true)
        val checked = plain.copy(containsIncompleteDownloads = true, downloadCheckedAtMs = 100)
        assertTrue(plain.withLatestDownloadReadiness(checked).possiblyIncomplete)
        assertTrue(checked.withLatestDownloadReadiness(plain).possiblyIncomplete)
        val finished = plain.copy(downloadCheckedAtMs = 200)
        assertFalse(checked.withLatestDownloadReadiness(finished).possiblyIncomplete)
    }
    @Test fun downloadChecksDoNotLeakBetweenDifferentFolders() {
        val checked = SmbEntry("Show", "Show", true, containsIncompleteDownloads = true, downloadCheckedAtMs = 100)
        val other = SmbEntry("Other", "Other", true)
        assertFalse(other.withLatestDownloadReadiness(checked).possiblyIncomplete)
    }
}
