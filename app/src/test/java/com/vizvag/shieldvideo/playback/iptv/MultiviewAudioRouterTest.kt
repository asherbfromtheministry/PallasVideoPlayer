package com.vizvag.shieldvideo.playback.iptv

import org.junit.Assert.*
import org.junit.Test

class MultiviewAudioRouterTest {
    @Test fun switchesDisableAllOtherPanesBeforeEnablingNewOwner() {
        val router = MultiviewAudioRouter()
        val events = mutableListOf<String>()
        val enabled = mutableSetOf<Int>()
        repeat(4) { slot -> router.attach(slot, Any()) { on ->
            if (on) enabled.add(slot) else enabled.remove(slot)
            assertTrue("Only one pane may produce audio", enabled.size <= 1)
            events.add("$slot:$on")
        } }
        listOf(0, 1, 3, 2, 0).forEach { slot ->
            events.clear()
            router.focus(slot)
            assertEquals(setOf(slot), enabled)
            assertEquals("$slot:true", events.last())
            assertTrue(events.dropLast(1).all { it.endsWith(":false") })
        }
    }
    @Test fun staleBlurCannotMuteNewFocus() {
        val router = MultiviewAudioRouter()
        var second = false
        router.attach(0, Any()) { }
        router.attach(1, Any()) { second = it }
        router.focus(0); router.focus(1); router.blur(0)
        assertTrue(second)
        router.blur(1); assertFalse(second)
    }
    @Test fun latePlayerRegistrationFollowsCurrentFocus() {
        val router = MultiviewAudioRouter()
        router.focus(2)
        var enabled = false
        router.attach(2, Any()) { enabled = it }
        assertTrue(enabled)
    }
    @Test fun staleDisposalDoesNotDetachReplacementPlayer() {
        val router = MultiviewAudioRouter()
        val old = Any(); val replacement = Any()
        router.attach(0, old) { }
        router.focus(0)
        var enabled = false
        router.attach(0, replacement) { enabled = it }
        router.detach(0, old)
        assertTrue(enabled)
        router.blur(0); assertFalse(enabled)
    }
    @Test fun newlyAttachedUnfocusedPaneStartsSilent() {
        val router = MultiviewAudioRouter()
        val events = mutableListOf<Boolean>()
        router.attach(0, Any()) { events.add(it) }
        assertEquals(listOf(false), events)
    }
    @Test fun losingWindowFocusSilencesAllPanes() {
        val router = MultiviewAudioRouter()
        var enabled = false
        router.attach(0, Any()) { enabled = it }
        router.focus(0); router.focus(null)
        assertFalse(enabled)
    }
}
