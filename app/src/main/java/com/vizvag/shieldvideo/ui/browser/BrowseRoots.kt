package com.vizvag.shieldvideo.ui.browser

import com.vizvag.shieldvideo.data.nas.NasPaths

/**
 * Normalizes configured NAS browse roots (`download`, `download/video`, `download/Recordings`).
 *
 * [BrowserUiState.selectedShare] stores a *video root* (share name, or `share/folder/...`),
 * not always a bare SMB share. [BrowserUiState.pathStack] is navigation beneath that root.
 */
object BrowseRoots {
    fun normalize(path: String): String =
        path.trim().trim('/').replace('\\', '/').lowercase()

    fun equals(a: String, b: String): Boolean = normalize(a) == normalize(b)

    /** SMB share name + optional folder path under the share. */
    fun parseRoot(path: String): Pair<String, String> {
        val parsed = NasPaths.parseFolderPath(path) ?: return path.trim().trim('/') to ""
        return parsed
    }

    /** Value for [BrowserUiState.selectedShare] from share + optional root folder. */
    fun toVideoRoot(share: String, rootFolder: String = ""): String {
        val s = share.trim().trim('/')
        val f = rootFolder.trim().trim('/').replace('\\', '/')
        return if (f.isBlank()) s else "$s/$f"
    }

    /** SMB path to list for the current browse location. */
    fun listPath(selectedShare: String, pathStack: List<String>): String {
        val (_, rootFolder) = parseRoot(selectedShare)
        val beneath = pathStack.joinToString("/")
        return when {
            rootFolder.isBlank() -> beneath
            beneath.isBlank() -> rootFolder
            else -> "$rootFolder/$beneath"
        }
    }

    /** True when [locationShare] + [pathStack] resolves to the same folder as [targetRoot]. */
    fun resolvesToRoot(selectedShare: String, pathStack: List<String>, targetRoot: String): Boolean {
        if (pathStack.isNotEmpty()) return false
        return equals(selectedShare, targetRoot)
    }

    /** True when the rail share icon for [shareName] matches the active browse location. */
    fun isShareRailSelected(
        shareName: String,
        selectedShare: String,
        pathStack: List<String>,
    ): Boolean {
        if (pathStack.isNotEmpty()) return false
        val (activeShare, activeRoot) = parseRoot(selectedShare)
        return activeRoot.isBlank() && shareName.equals(activeShare, ignoreCase = true)
    }

    /** True when the DVR rail slot matches the active browse location. */
    fun isDvrRailSelected(recordingFolder: String, selectedShare: String, pathStack: List<String>): Boolean =
        !recordingFolder.isBlank() &&
            pathStack.isEmpty() &&
            equals(recordingFolder, selectedShare)

    /** True when browsing the configured NAS recording folder or a subfolder of it. */
    fun isUnderRecordingRoot(
        recordingRoot: String,
        selectedShare: String,
        pathStack: List<String>,
    ): Boolean {
        if (recordingRoot.isBlank()) return false
        val (recShare, recFolder) = parseRoot(recordingRoot)
        val (curShare, _) = parseRoot(selectedShare)
        if (!curShare.equals(recShare, ignoreCase = true)) return false
        if (recFolder.isBlank()) return true
        val currentFolderPath = listPath(selectedShare, pathStack)
        return currentFolderPath.equals(recFolder, ignoreCase = true) ||
            currentFolderPath.startsWith("${recFolder.trimEnd('/')}/", ignoreCase = true)
    }

    /** Rail focus should land on this share row (library sub-root or bare share). */
    fun isShareRailFocusAnchor(shareName: String, selectedShare: String, dvrSelected: Boolean): Boolean {
        if (dvrSelected) return false
        val (activeShare, _) = parseRoot(selectedShare)
        return shareName.equals(activeShare, ignoreCase = true)
    }
}
