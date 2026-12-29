package com.vizvag.shieldvideo.data.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SponsorBlockTest {
    @Test
    fun `only selected skip segments for the exact video are decoded`() {
        val response = """
            [
              {"videoID":"other", "segments":[{"segment":[0,3], "category":"sponsor", "actionType":"skip"}]},
              {"videoID":"target", "segments":[
                {"segment":[8,12.0012], "category":"selfpromo", "actionType":"skip", "videoDuration":60},
                {"segment":[12,15], "category":"sponsor", "actionType":"mute"},
                {"segment":[0,3], "category":"intro", "actionType":"skip"},
                {"segment":[6,5], "category":"sponsor", "actionType":"skip"},
                {"segment":[4,6], "category":"sponsor", "actionType":"skip", "videoDuration":0}
              ]}
            ]
        """.trimIndent().reader()
        val categories = SponsorBlockCategory.fromIds(setOf("sponsor", "selfpromo", "unknown"))

        assertEquals(
            listOf(SponsorBlockSegment(4_000, 6_000, 0), SponsorBlockSegment(8_000, 12_002, 60_000)),
            SponsorBlock.decodeSegments(response, "target", categories),
        )
    }

    @Test
    fun `overlapping segments skip in one seek without using stale timings`() {
        val segments = listOf(
            SponsorBlockSegment(500, 7_000, 40_000),
            SponsorBlockSegment(1_000, 2_500, 60_000),
            SponsorBlockSegment(2_000, 3_000, 0),
            SponsorBlockSegment(4_000, 5_000, 60_000),
        )

        assertNull(SponsorBlock.skipTarget(segments, 900, 60_000))
        assertEquals(3_000L, SponsorBlock.skipTarget(segments, 1_000, 60_000))
        assertNull(SponsorBlock.skipTarget(segments, 3_000, 60_000))
        assertNull(SponsorBlock.skipTarget(segments, 1_000, -1))
    }

    @Test
    fun `outro ending just beyond the media duration skips to the end`() {
        val segments = listOf(SponsorBlockSegment(58_000, 60_500, 60_200))

        assertEquals(60_000L, SponsorBlock.skipTarget(segments, 58_000, 60_000))
        assertNull(SponsorBlock.skipTarget(segments, 60_000, 60_000))
    }
}
