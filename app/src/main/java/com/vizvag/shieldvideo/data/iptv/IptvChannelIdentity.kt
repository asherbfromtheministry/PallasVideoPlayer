package com.vizvag.shieldvideo.data.iptv

import org.json.JSONObject

internal data class IptvChannelIdentity(
    val streamKey: String,
    val name: String,
    val group: String,
    val tvgId: String
) {
    companion object {
        private val whitespace = Regex("\\s+")

        fun from(channel: IptvChannel) = IptvChannelIdentity(
            streamKey = M3uParser.streamKey(channel),
            name = normalize(channel.name),
            group = normalize(channel.group),
            tvgId = normalize(channel.tvgId.orEmpty())
        )

        private fun normalize(value: String) = value.trim().lowercase().replace(whitespace, " ")

        fun decode(raw: String?): Map<String, IptvChannelIdentity> {
            if (raw == null) return emptyMap()
            return runCatching {
                val stored = JSONObject(raw)
                buildMap {
                    stored.keys().forEach { id ->
                        val identity = stored.optJSONObject(id) ?: return@forEach
                        put(id, IptvChannelIdentity(
                            streamKey = identity.getString("streamKey"),
                            name = identity.getString("name"),
                            group = identity.getString("group"),
                            tvgId = identity.getString("tvgId")
                        ))
                    }
                }
            }.getOrDefault(emptyMap())
        }

        fun encode(identities: Map<String, IptvChannelIdentity>): String =
            JSONObject().apply {
                identities.forEach { (id, identity) ->
                    put(id, JSONObject()
                        .put("streamKey", identity.streamKey)
                        .put("name", identity.name)
                        .put("group", identity.group)
                        .put("tvgId", identity.tvgId))
                }
            }.toString()
    }
}

/** Maps current catalogue IDs to saved selections, leaving missing or ambiguous entries intact. */
internal fun resolveSavedIptvChannels(
    savedIds: Set<String>,
    identities: Map<String, IptvChannelIdentity>,
    channels: List<IptvChannel>
): Map<String, String> {
    if (savedIds.isEmpty()) return emptyMap()
    val catalogue = channels.associateBy { it.id }
    val exact = savedIds.filter { it in catalogue }.associateWith { it }
    val missing = savedIds - exact.keys
    if (missing.isEmpty()) return exact

    val candidates = catalogue.values
    val legacy = if (missing.any { it !in identities }) {
        candidates.groupBy(M3uParser::idWithoutGuideId)
    } else {
        emptyMap()
    }
    val byIdentity by lazy { candidates.associate { it.id to IptvChannelIdentity.from(it) } }
    val matches = missing.mapNotNull { savedId ->
        val known = identities[savedId]
        val currentId = if (known == null) {
            legacy[savedId]?.singleOrNull()?.id
        } else {
            findChannel(known, byIdentity)
        }
        currentId?.takeUnless { it in exact }?.let { it to savedId }
    }
    // A replacement may not take the place of two different saved channels.
    val unique = matches.groupBy({ it.first }, { it.second }).mapNotNull { (currentId, saved) ->
        saved.singleOrNull()?.let { currentId to it }
    }
    return exact + unique
}

private fun findChannel(
    saved: IptvChannelIdentity,
    candidates: Map<String, IptvChannelIdentity>
): String? {
    val sameStream = candidates.filterValues { it.streamKey == saved.streamKey }
    val sameName = (sameStream.ifEmpty { candidates }).filterValues { it.name == saved.name }
    val sameGroup = sameName.filterValues { it.group == saved.group }
    val best = sameGroup.ifEmpty { sameName }.ifEmpty { sameStream }
    if (best.size == 1) return best.keys.single()
    if (saved.tvgId.isBlank()) return null
    return best.entries.singleOrNull { it.value.tvgId == saved.tvgId }?.key
}
