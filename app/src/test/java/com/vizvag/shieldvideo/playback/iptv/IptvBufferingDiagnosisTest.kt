package com.vizvag.shieldvideo.playback.iptv

import org.junit.Assert.*
import org.junit.Test

class IptvBufferingDiagnosisTest {
    @Test fun slowStreamDoesNotBlameInternetWithoutEvidence() {
        val result = diagnoseIptvBuffering(IptvBufferingEvidence(2_000_000, 8_000_000))
        assertTrue(result.contains("too slow"))
        assertTrue(result.contains("connection or the provider"))
    }
    @Test fun serverErrorTakesPriorityOverWeakWifi() {
        val result = diagnoseIptvBuffering(IptvBufferingEvidence(
            1_000_000, 8_000_000, weakWifi = true, requestFailure = "Provider server error (HTTP 503)"))
        assertTrue(result.startsWith("Provider problem"))
    }
    @Test fun weakWifiRequiresSlowDeliveryOrStall() {
        assertTrue(diagnoseIptvBuffering(IptvBufferingEvidence(
            1_000_000, 8_000_000, weakWifi = true)).startsWith("Likely connection problem"))
        assertFalse(diagnoseIptvBuffering(IptvBufferingEvidence(
            12_000_000, 8_000_000, weakWifi = true)).contains("connection problem"))
    }
    @Test fun missingBitrateDoesNotInventSpeedDiagnosis() {
        assertFalse(diagnoseIptvBuffering(IptvBufferingEvidence(1_000_000)).contains("too slow"))
    }
    @Test fun disconnectedNetworkIsReportedDirectly() {
        assertTrue(diagnoseIptvBuffering(IptvBufferingEvidence(connected = false)).contains("no active network"))
    }
    @Test fun silentStreamDoesNotProveProviderFault() {
        val result = diagnoseIptvBuffering(IptvBufferingEvidence(noDataSeconds = 12))
        assertTrue(result.contains("unconfirmed"))
    }
    @Test fun transferWindowNeedsEvidenceExpiresAndResets() {
        val window = IptvTransferWindow()
        window.add(1000, 125_000, 1000)
        assertNull(window.bitsPerSecond(1000))
        window.add(3000, 250_000, 2000)
        assertEquals(1_000_000L, window.bitsPerSecond(3000))
        assertNull(window.bitsPerSecond(20_000))
        window.add(21_000, 375_000, 3000)
        window.clear()
        assertNull(window.bitsPerSecond(21_000))
    }
}
