package com.vizvag.shieldvideo.data.nas

import com.vizvag.shieldvideo.data.smb.SmbEntry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A subdirectory is not evidence of media: installer/runtime trees contain many of them. */
internal suspend fun probeBrowsableFolder(
    path: String,
    depth: Int = 0,
    listChildren: suspend (String) -> List<SmbEntry>?,
): Boolean {
    currentCoroutineContext().ensureActive()
    // Do not hide a deep tree whose contents we have not verified.
    if (depth >= 8) return true
    val children = listChildren(path)?.filterNot {
        it.isDirectory && NasPaths.isIgnoredDirectoryName(it.name)
    } ?: return true
    if (children.any { !it.isDirectory &&
            ((NasPaths.isVideoFile(it.name) && !NasPaths.isProgressSidecar(it.name)) ||
                NasPaths.isArchiveFile(it.name)) }) return true
    for (child in children.filter { it.isDirectory }) {
        if (probeBrowsableFolder(child.path, depth + 1, listChildren)) return true
    }
    return false
}
