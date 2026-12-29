package com.vizvag.shieldvideo.music.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class DownloadTransferTest {
    @Test fun progressMatchesSavedBytesAndOriginalContent() {
        val bytes = ByteArray(400_000) { (it % 251).toByte() }
        val saved = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        val count = copyDownloadStream(ByteArrayInputStream(bytes), saved, bytes.size.toLong(),
            onProgress = { value, total -> assertEquals(400_000L, total); progress.add(value) })
        assertEquals(400_000L, count)
        assertArrayEquals(bytes, saved.toByteArray())
        assertEquals(0L, progress.first())
        assertEquals(400_000L, progress.last())
        assertTrue(progress.zipWithNext().all { it.second >= it.first })
    }
    @Test(expected = IOException::class) fun truncatedTransferFails() {
        copyDownloadStream(ByteArrayInputStream(ByteArray(30)), ByteArrayOutputStream(), 100)
    }
    @Test(expected = IOException::class) fun emptyTransferFails() {
        copyDownloadStream(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), null)
    }
    @Test fun apiErrorIsNeverSavedAsMusic() {
        val saved = ByteArrayOutputStream()
        try {
            copyDownloadStream(ByteArrayInputStream("{\"success\":false,\"error\":{\"code\":119}}".toByteArray()), saved, null)
            fail("API error must fail")
        } catch (_: IOException) { assertEquals(0, saved.size()) }
    }
    @Test(expected = CancellationException::class) fun cancellationStopsTransfer() {
        copyDownloadStream(ByteArrayInputStream(ByteArray(500_000)), ByteArrayOutputStream(), null,
            checkCancelled = { throw CancellationException() })
    }
    @Test fun unknownSizeStillReportsBytes() {
        var last = -1L
        copyDownloadStream(ByteArrayInputStream(ByteArray(42)), ByteArrayOutputStream(), null,
            onProgress = { bytes, total -> assertNull(total); last = bytes })
        assertEquals(42L, last)
    }
    @Test fun overallProgressIncludesCurrentFileAndCompletedFiles() {
        val progress = MusicDownloadProgress(active = true, total = 4, completed = 1, bytes = 50, totalBytes = 100)
        assertEquals(0.5f, progress.fileFraction!!, 0.001f)
        assertEquals(0.375f, progress.overallFraction, 0.001f)
    }
}
