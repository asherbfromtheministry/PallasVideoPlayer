package com.vizvag.shieldvideo.data.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvChannelIdentityTest {
    @Test
    fun legacyFavoriteResolvesWhenProviderFillsInGuideId() {
        val before = channel()
        val after = channel(tvgId = "news.uk")

        assertEquals(
            mapOf(after.id to before.id),
            resolveSavedIptvChannels(setOf(before.id), emptyMap(), listOf(after))
        )
    }

    @Test
    fun savedIdentitySurvivesStreamRotationAndGuideMetadataChanges() {
        val before = channel(tvgId = "news.uk")
        val after = channel(url = "https://new.example/live/42", tvgId = "newsHD.uk")
        val otherGroup = channel(group = "Local", url = "https://new.example/live/43")

        assertEquals(
            mapOf(after.id to before.id),
            resolveSavedIptvChannels(setOf(before.id), identities(before), listOf(otherGroup, after))
        )
    }

    @Test
    fun sameStreamSurvivesAChannelRenameAndGroupMove() {
        val before = channel()
        val after = channel(name = "UK News in HD", group = "News HD", tvgId = "news.uk")

        assertEquals(
            mapOf(after.id to before.id),
            resolveSavedIptvChannels(setOf(before.id), identities(before), listOf(after))
        )
    }

    @Test
    fun ambiguousVariantsAreLeftUnresolvedAndExactMatchesKeepTheirOwnSelection() {
        val before = channel(tvgId = "news.uk")
        val after = channel(url = "https://new.example/live/42", tvgId = "newsHD.uk")
        val other = channel(url = "https://new.example/live/43", tvgId = "newsSD.uk")
        val saved = identities(before)

        assertTrue(resolveSavedIptvChannels(setOf(before.id), saved, listOf(after, other)).isEmpty())
        assertTrue(resolveSavedIptvChannels(setOf(before.id), saved, emptyList()).isEmpty())
        assertEquals(
            mapOf(after.id to before.id),
            resolveSavedIptvChannels(setOf(before.id), saved, listOf(after))
        )
        assertEquals(
            mapOf(after.id to after.id),
            resolveSavedIptvChannels(setOf(before.id, after.id), saved, listOf(after))
        )
    }

    @Test
    fun customNameFollowsItsOwnStreamVariantWhenGuideIdsChange() {
        val before = channel(name = "HEVC FHD Channel 5 HEVC")
        val after = channel(name = before.name, tvgId = "channel5.uk")
        val other = channel(name = before.name, tvgId = "channel5.uk", url = "https://new.example/live/43")
        val names = mapOf(before.id to "Channel 5")

        val resolved = resolveSavedIptvChannels(names.keys, identities(before), listOf(other, after))
        assertEquals(mapOf(after.id to "Channel 5"), resolved.mapValues { names.getValue(it.value) })
    }

    private fun identities(channel: IptvChannel) = mapOf(channel.id to IptvChannelIdentity.from(channel))

    private fun channel(
        name: String = "UK News",
        group: String = "United Kingdom",
        url: String = "https://old.example/live/42",
        tvgId: String = ""
    ): IptvChannel = M3uParser.parse(
        """
        #EXTM3U
        #EXTINF:-1 tvg-id="$tvgId" group-title="$group",$name
        $url
        """.trimIndent()
    ).single()
}
