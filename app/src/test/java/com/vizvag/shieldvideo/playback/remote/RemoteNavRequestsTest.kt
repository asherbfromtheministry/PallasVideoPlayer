package com.vizvag.shieldvideo.playback.remote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteNavRequestsTest {
    @After
    fun clear() {
        RemoteNavRequests.discardThrough(Long.MAX_VALUE)
    }

    @Test
    fun routeCarriesSourceAndExpires() {
        RemoteNavRequests.requestRoute("podcasts", source = "test_remote")

        val request = checkNotNull(RemoteNavRequests.pendingRoute.value)
        assertEquals("podcasts", request.route)
        assertEquals("test_remote", request.source)
        assertTrue(request.isFresh(nowMs = request.requestedAtMs))
        assertFalse(request.isFresh(nowMs = Long.MAX_VALUE))
    }

    @Test
    fun videoReturnDiscardsMusicNavigationFromBeforeTheLaunch() {
        RemoteNavRequests.requestRoute("music")
        val request = checkNotNull(RemoteNavRequests.pendingRoute.value)

        RemoteNavRequests.discardThrough(launchedAtMs = request.requestedAtMs)

        assertNull(RemoteNavRequests.pendingRoute.value)
        assertFalse(RemoteNavRequests.consume(request))
    }

    @Test
    fun videoReturnKeepsMusicNavigationRequestedAfterTheLaunch() {
        RemoteNavRequests.requestRoute("music")
        val request = checkNotNull(RemoteNavRequests.pendingRoute.value)

        RemoteNavRequests.discardThrough(launchedAtMs = request.requestedAtMs - 1)

        assertTrue(RemoteNavRequests.consume(request))
    }

    @Test
    fun consumingAnOlderMusicRequestKeepsItsReplacement() {
        RemoteNavRequests.requestRoute("music")
        val older = checkNotNull(RemoteNavRequests.pendingRoute.value)
        RemoteNavRequests.requestRoute("music")
        val newer = checkNotNull(RemoteNavRequests.pendingRoute.value)

        assertFalse(RemoteNavRequests.consume(older))
        assertTrue(RemoteNavRequests.consume(newer))
    }
}
