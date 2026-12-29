package com.vizvag.shieldvideo.playback.remote

/** Artwork already chosen by the TV; only queued/current track IDs may be requested over HTTP. */
internal object RemoteMusicArtwork {
    private val entries = object : LinkedHashMap<String, Pair<Any?, Any?>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Any?, Any?>>?) = size > 32
    }
    @Synchronized fun publish(id: String, album: Any?, track: Any?) { entries[id] = album to track }
    @Synchronized fun version(id: String): Int = entries[id]?.hashCode() ?: 0
    @Synchronized fun get(id: String, kind: String): Any? = entries[id]?.let {
        if (kind == "track") it.second ?: it.first else it.first ?: it.second
    }
}
