package com.vizvag.shieldvideo.ui.browser

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BrowseNavRequestsTest {
    @Before
    @After
    fun clearPendingRequest() {
        BrowseNavRequests.consumePending()
    }

    @Test
    fun searchOnlyRequestKeepsCurrentShare() {
        BrowseNavRequests.requestOpenSearch()

        val request = BrowseNavRequests.consumePending()

        assertNull(request?.selectedShare)
        assertTrue(request?.openSearch == true)
    }

    @Test
    fun shareAndSearchAreConsumedAsOneCommand() {
        BrowseNavRequests.requestShare("docs")
        BrowseNavRequests.requestOpenSearch()

        val request = BrowseNavRequests.consumePending()

        assertEquals("docs", request?.selectedShare)
        assertTrue(request?.openSearch == true)
        assertNull(BrowseNavRequests.consumePending())
    }

    @Test
    fun folderRequestDoesNotLeaveASecondRootNavigationBehind() {
        BrowseNavRequests.requestFolder("docs", listOf("manuals"), flatView = true)

        val request = BrowseNavRequests.consumePending()

        assertEquals("docs", request?.selectedShare)
        assertEquals(listOf("manuals"), request?.pathStack)
        assertTrue(request?.flatView == true)
        assertNull(BrowseNavRequests.consumePending())
    }
}
