package com.vizvag.shieldvideo.playback.iptv

import com.vizvag.shieldvideo.data.iptv.IptvWatchTime
import com.vizvag.shieldvideo.playback.iptv.IptvWatchTimer.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IptvWatchTimerTest {
    @Test
    fun `counts startup and stalls while excluding paused time`() {
        val timer = IptvWatchTimer()
        timer.transition(Phase.BUFFERING, 1_000)
        timer.transition(Phase.PLAYING, 2_000)
        timer.transition(Phase.BUFFERING, 8_000)
        timer.transition(Phase.INACTIVE, 10_000)
        timer.transition(Phase.PLAYING, 30_000)
        timer.transition(Phase.INACTIVE, 33_000)

        val watched = timer.drain(45_000)
        assertEquals(IptvWatchTime(playingMs = 9_000, bufferingMs = 3_000), watched)
        assertEquals(750, watched.scoreInTenths)
    }

    @Test
    fun `checkpoint and channel change count each interval only once`() {
        val timer = IptvWatchTimer()
        timer.transition(Phase.PLAYING, 100)
        val checkpoint = timer.drain(5_100)
        timer.transition(Phase.BUFFERING, 9_100)
        timer.transition(Phase.INACTIVE, 10_100)
        val endOfChannel = timer.drain(10_100)

        timer.transition(Phase.BUFFERING, 10_200)
        val nextChannel = timer.drain(11_200)

        assertEquals(IptvWatchTime(playingMs = 9_000, bufferingMs = 1_000), checkpoint + endOfChannel)
        assertEquals(IptvWatchTime(bufferingMs = 1_000), nextChannel)
        assertEquals(0, nextChannel.scoreInTenths)
    }

    @Test
    fun `combines viewing sessions by elapsed time and leaves unplayed channels unrated`() {
        assertNull(IptvWatchTime().scoreInTenths)
        val longSession = IptvWatchTime(playingMs = 59_000)
        val shortSession = IptvWatchTime(bufferingMs = 1_000)
        assertEquals(1_000, longSession.scoreInTenths)
        assertEquals(983, (longSession + shortSession).scoreInTenths)
        assertEquals(999, (longSession + IptvWatchTime(bufferingMs = 1)).scoreInTenths)
    }
}
