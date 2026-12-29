package com.vizvag.shieldvideo.music.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioLibraryTest {
    @Test
    fun musicAndAudiobooksAreDisjoint() {
        assertTrue(AudioLibrary.Music.containsPath("/music/Artist/Album/01.mp3"))
        assertFalse(AudioLibrary.Music.containsPath("/audiobooks/Author/Book/01.m4b"))

        assertTrue(AudioLibrary.Audiobooks.containsPath("/Audiobooks/Author/Book/01.m4b"))
        assertFalse(AudioLibrary.Audiobooks.containsPath("music/Artist/Album/01.mp3"))
    }

    @Test
    fun matchingDoesNotIncludeSimilarSiblingNames() {
        assertFalse(AudioLibrary.Music.containsPath("/music-videos/concert.mp3"))
        assertFalse(AudioLibrary.Audiobooks.containsPath("/audiobooks-old/book.mp3"))
    }

    @Test
    fun userSelectedRootsControlLibraryMembership() {
        val roots = listOf("/Media/Spoken Books", "/Archive/Audiobooks")

        assertTrue(AudioLibrary.Audiobooks.containsPath("/Media/Spoken Books/Author/Book.m4b", roots))
        assertTrue(AudioLibrary.Audiobooks.containsPath("/archive/audiobooks/Classic/01.mp3", roots))
        assertFalse(AudioLibrary.Audiobooks.containsPath("/Audiobooks/Unselected/Book.m4b", roots))
    }
}
