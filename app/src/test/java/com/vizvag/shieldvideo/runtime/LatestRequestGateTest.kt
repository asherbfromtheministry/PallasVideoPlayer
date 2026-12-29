package com.vizvag.shieldvideo.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LatestRequestGateTest {
    @Test
    fun onlyNewestRequestCanPublishWhenWorkCompletesOutOfOrder() {
        val gate = LatestRequestGate()
        val groupA = gate.next()
        val groupB = gate.next()
        val groupC = gate.next()

        assertFalse(gate.isCurrent(groupA))
        assertFalse(gate.isCurrent(groupB))
        assertTrue(gate.isCurrent(groupC))
    }
}
