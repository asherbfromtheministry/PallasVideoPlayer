package com.vizvag.shieldvideo.music.data

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Bounded streaming with real byte progress; never publish empty/truncated or API-error files. */
internal fun copyDownloadStream(
    input: InputStream,
    output: OutputStream,
    totalBytes: Long?,
    checkCancelled: () -> Unit = {},
    onProgress: (Long, Long?) -> Unit = { _, _ -> },
): Long {
    checkCancelled()
    val source = input.buffered()
    source.mark(512)
    val prefix = ByteArray(512)
    val prefixCount = source.read(prefix)
    source.reset()
    val head = if (prefixCount > 0) String(prefix, 0, prefixCount, Charsets.UTF_8).trimStart() else ""
    if (head.startsWith("{") && head.contains("\"success\"")) {
        throw IOException("NAS returned an API error instead of an audio file")
    }
    var copied = 0L
    onProgress(0, totalBytes)
    val buffer = ByteArray(128 * 1024)
    while (true) {
        checkCancelled()
        val count = source.read(buffer)
        if (count < 0) break
        if (count == 0) continue
        checkCancelled()
        output.write(buffer, 0, count)
        copied += count
        onProgress(copied, totalBytes)
    }
    checkCancelled()
    if (copied == 0L) throw IOException("NAS returned an empty file")
    if (totalBytes != null && totalBytes >= 0 && copied != totalBytes) {
        throw IOException("Download interrupted: received $copied of $totalBytes bytes")
    }
    return copied
}
