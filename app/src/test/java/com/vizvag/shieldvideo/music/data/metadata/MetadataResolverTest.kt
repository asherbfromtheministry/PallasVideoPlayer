package com.vizvag.shieldvideo.music.data.metadata

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataResolverTest {

    @Test
    fun recognizesAudiobookAndModernAudioExtensions() {
        assertTrue(MetadataResolver.isAudioFile("The Fellowship of the Ring - Part 01.m4b"))
        assertTrue(MetadataResolver.isAudioFile("chapter-02.OPUS"))
        assertTrue(MetadataResolver.isAudioFile("chapter-03.aiff"))
        assertFalse(MetadataResolver.isAudioFile("cover.jpg"))
    }
}
