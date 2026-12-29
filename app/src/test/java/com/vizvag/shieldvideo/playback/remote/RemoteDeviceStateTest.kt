package com.vizvag.shieldvideo.playback.remote

import org.junit.Assert.*
import org.junit.Test

class RemoteDeviceStateTest {
    private val lounge = RemoteDevice("lounge", "192.0.2.10", 8765)
    @Test fun currentDeviceTrackWinsOverStaleQueuePosition() {
        val current = RemoteQueueItem("new", "TV track", "TV artist", albumTitle = "TV album", year = 2021)
        val status = RemoteStatus("lounge", RemotePlaybackMode.Music, queue = listOf(RemoteQueueItem("old", "Old queue row")), queueIndex = 0, nowPlaying = current)
        assertEquals("TV album", status.currentMusicItem()?.albumTitle)
        assertEquals("TV track", status.currentMusicItem()?.title)
        assertEquals(2021, status.currentMusicItem()?.year)
    }
    @Test fun oldServerUsesItsOwnQueueIndex() {
        val status = RemoteStatus("lounge", RemotePlaybackMode.Music,
            queue = listOf(RemoteQueueItem("a", "First"), RemoteQueueItem("b", "Second")), queueIndex = 1)
        assertEquals("Second", status.currentMusicItem()?.title)
    }
    @Test fun invalidQueueIndexUsesCurrentTitleInsteadOfWrongAlbum() {
        val status = RemoteStatus("lounge", RemotePlaybackMode.Music, title = "Current", subtitle = "TV artist",
            queue = listOf(RemoteQueueItem("old", "Other", albumTitle = "Wrong album")), queueIndex = -1)
        assertEquals("Current", status.currentMusicItem()?.title)
        assertEquals("", status.currentMusicItem()?.albumTitle)
    }
    @Test fun repliesFromAnotherRoomAreRejected() {
        assertFalse(RemoteStatus("bedroom", RemotePlaybackMode.Music).matchesTarget(lounge))
        assertTrue(RemoteStatus("LOUNGE", RemotePlaybackMode.Music).matchesTarget(lounge))
        assertFalse(RemoteStatus("lounge", RemotePlaybackMode.Music).matchesTarget(null))
    }
    @Test fun roomPlaybackRequiresAnOnlineRoomAndItsOwnPlayingStatus() {
        val music = RemoteStatus("lounge", RemotePlaybackMode.Music, title = "Last track")
        val video = RemoteStatus("lounge", RemotePlaybackMode.NasVideo, title = "Current video", isPlaying = true)

        assertNull(music.activeRoomPlayback(lounge, online = true))
        assertNull(music.copy(isPlaying = true).activeRoomPlayback(lounge, online = false))
        assertNull(video.copy(deviceId = "bedroom").activeRoomPlayback(lounge, online = true))
        assertNull(video.copy(mode = RemotePlaybackMode.Idle).activeRoomPlayback(lounge, online = true))
        assertEquals(video, video.activeRoomPlayback(lounge, online = true))
    }
    @Test fun artworkBelongsToTheTvAndNeverUsesItsLocalFilePathOnThePhone() {
        assertEquals("http://192.0.2.10:8765/v1/music/artwork?id=a", remoteArtworkUrl(lounge, "/v1/music/artwork?id=a"))
        assertNull(remoteArtworkUrl(lounge, "file:///data/old-phone-album.jpg"))
        assertNull(remoteArtworkUrl(lounge, ""))
    }
    @Test fun initialDeviceCheckDoesNotInventOfflineStatus() {
        val health = RemoteReachability()
        assertNull(health.record("lounge", false))
        assertNull(health.record("lounge", false))
        assertEquals(false, health.record("lounge", false))
    }
    @Test fun transientTimeoutDoesNotTurnOnlineTvOffline() {
        val health = RemoteReachability()
        assertEquals(true, health.record("lounge", true))
        assertEquals(true, health.record("lounge", false))
        assertEquals(true, health.record("lounge", false))
        assertEquals(true, health.record("lounge", true))
        assertEquals(true, health.record("lounge", false))
    }
    @Test fun offlineDevicesCanRecoverOnNextSuccessfulProbe() {
        val health = RemoteReachability()
        repeat(3) { health.record("lounge", false) }
        assertEquals(true, health.record("lounge", true))
    }
}
