package com.vizvag.shieldvideo.ui.browser

import android.content.Context
import org.json.JSONArray

/** Durable browser return point used after an external player or process recreation. */
data class SavedBrowserLocation(
    val share: String,
    val pathStack: List<String>,
    val flatView: Boolean,
    val focusedPath: String?,
)

class BrowserLocationStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): SavedBrowserLocation? {
        val share = prefs.getString(KEY_SHARE, null)?.takeIf { it.isNotBlank() } ?: return null
        val path = runCatching {
            val array = JSONArray(prefs.getString(KEY_PATH, "[]"))
            buildList(array.length()) {
                for (index in 0 until array.length()) add(array.optString(index))
            }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
        return SavedBrowserLocation(
            share = share,
            pathStack = path,
            flatView = prefs.getBoolean(KEY_FLAT, false),
            focusedPath = prefs.getString(KEY_FOCUS, null),
        )
    }

    fun save(location: SavedBrowserLocation) {
        val path = JSONArray().apply { location.pathStack.forEach(::put) }.toString()
        prefs.edit()
            .putString(KEY_SHARE, location.share)
            .putString(KEY_PATH, path)
            .putBoolean(KEY_FLAT, location.flatView)
            .putString(KEY_FOCUS, location.focusedPath)
            .apply()
    }

    private companion object {
        const val PREFS = "browser_location"
        const val KEY_SHARE = "share"
        const val KEY_PATH = "path"
        const val KEY_FLAT = "flat"
        const val KEY_FOCUS = "focus"
    }
}
