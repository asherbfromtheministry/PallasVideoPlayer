package com.vizvag.shieldvideo.data.iptv

import android.content.Context

class IptvFavoritesStore(context: Context) {
    private val prefs = context.getSharedPreferences("iptv_favorites", Context.MODE_PRIVATE)
    private var resolution: Resolution? = null

    private data class Resolution(
        val playlistId: String,
        val channels: List<IptvChannel>,
        val savedIds: Set<String>,
        val encodedIdentities: String?,
        val savedIdsByChannelId: Map<String, String>
    )

    @Synchronized
    fun savedIdsByChannelId(playlistId: String, channels: List<IptvChannel>): Map<String, String> {
        val savedIds = prefs.getStringSet(key(playlistId), emptySet()).orEmpty()
        val encoded = prefs.getString(identityKey(playlistId), null)
        resolution?.let {
            if (it.playlistId == playlistId && it.channels === channels &&
                it.savedIds == savedIds && it.encodedIdentities == encoded
            ) {
                return it.savedIdsByChannelId
            }
        }
        val matches = resolveSavedIptvChannels(savedIds, IptvChannelIdentity.decode(encoded), channels)
        resolution = Resolution(playlistId, channels, savedIds, encoded, matches)
        return matches
    }

    /** Anchor existing selections while their channels can still be identified. */
    @Synchronized
    fun rememberChannels(playlistId: String, channels: List<IptvChannel>) {
        val matches = savedIdsByChannelId(playlistId, channels)
        val identities = IptvChannelIdentity.decode(prefs.getString(identityKey(playlistId), null))
        val missing = matches.filterValues { it !in identities }
        if (missing.isEmpty()) return
        val channelsById = channels.associateBy { it.id }
        val added = missing.entries.associate { (currentId, savedId) ->
            savedId to IptvChannelIdentity.from(channelsById.getValue(currentId))
        }
        prefs.edit().putString(identityKey(playlistId), IptvChannelIdentity.encode(identities + added)).apply()
    }

    @Synchronized
    fun toggle(playlistId: String, channel: IptvChannel, channels: List<IptvChannel>) {
        val ids = prefs.getStringSet(key(playlistId), emptySet()).orEmpty().toMutableSet()
        val identities = IptvChannelIdentity.decode(prefs.getString(identityKey(playlistId), null)).toMutableMap()
        val storedId = savedIdsByChannelId(playlistId, channels)[channel.id] ?: channel.id
        if (ids.remove(storedId)) {
            identities.remove(storedId)
        } else {
            ids.add(storedId)
            identities[storedId] = IptvChannelIdentity.from(channel)
        }
        prefs.edit()
            .putStringSet(key(playlistId), ids)
            .putString(identityKey(playlistId), IptvChannelIdentity.encode(identities))
            .apply()
    }

    private fun key(playlistId: String) = "fav_$playlistId"
    private fun identityKey(playlistId: String) = "identities_$playlistId"
}
