package com.aetherweb.app

import com.aetherweb.app.hybrid.AutoConnectGuard
import com.aetherweb.app.hybrid.SavedContactsStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AutoConnectGuardTest {

    @Before
    fun setUp() {
        AutoConnectGuard.resetForTest()
        SavedContactsStore.resetForTest()
    }

    @After
    fun tearDown() {
        AutoConnectGuard.resetForTest()
        SavedContactsStore.resetForTest()
    }

    @Test
    fun hotspotAutoJoin_blocksWhenZeroPopupPathExists() {
        // Shared Wi-Fi connected -> never drop Wi-Fi for hotspot
        assertFalse(
            AutoConnectGuard.shouldAutoJoinHotspot(
                ssid = "AirChat_1234",
                pwd = "secretpassword",
                autoJoinEnabled = true,
                isHotspotActive = false,
                isWifiConnected = true,
                hasLanPeers = false,
                hasWifiAwarePeers = false,
                nowMs = 1_000L
            )
        )
        // LAN peers present -> zero-popup LAN wins
        assertFalse(
            AutoConnectGuard.shouldAutoJoinHotspot(
                ssid = "AirChat_1234",
                pwd = "secretpassword",
                autoJoinEnabled = true,
                isHotspotActive = false,
                isWifiConnected = false,
                hasLanPeers = true,
                hasWifiAwarePeers = false,
                nowMs = 1_000L
            )
        )
        // Wi-Fi Aware NAN peers present -> zero-popup NAN wins
        assertFalse(
            AutoConnectGuard.shouldAutoJoinHotspot(
                ssid = "AirChat_1234",
                pwd = "secretpassword",
                autoJoinEnabled = true,
                isHotspotActive = false,
                isWifiConnected = false,
                hasLanPeers = false,
                hasWifiAwarePeers = true,
                nowMs = 1_000L
            )
        )
        // Private hotspot or disabled auto-join -> never join
        assertFalse(
            AutoConnectGuard.shouldAutoJoinHotspot(
                ssid = "AirChat_1234",
                pwd = "PRIVATE",
                autoJoinEnabled = true,
                isHotspotActive = false,
                isWifiConnected = false,
                hasLanPeers = false,
                hasWifiAwarePeers = false,
                nowMs = 1_000L
            )
        )
        // Truly offline with no zero-popup path -> allow first attempt
        assertTrue(
            AutoConnectGuard.shouldAutoJoinHotspot(
                ssid = "AirChat_1234",
                pwd = "secretpassword",
                autoJoinEnabled = true,
                isHotspotActive = false,
                isWifiConnected = false,
                hasLanPeers = false,
                hasWifiAwarePeers = false,
                nowMs = 1_000L
            )
        )
    }

    @Test
    fun hotspotAutoJoin_appliesExponentialBackoffAndResetsOnSuccess() {
        AutoConnectGuard.recordHotspotAttempt("AirChat_99", nowMs = 10_000L)
        // 1st failure -> 30s backoff
        assertFalse(
            AutoConnectGuard.shouldAutoJoinHotspot("AirChat_99", "pass1234", true, false, false, false, false, nowMs = 25_000L)
        )
        assertTrue(
            AutoConnectGuard.shouldAutoJoinHotspot("AirChat_99", "pass1234", true, false, false, false, false, nowMs = 45_000L)
        )
        // 2nd failure -> 60s backoff
        AutoConnectGuard.recordHotspotFailure("AirChat_99", nowMs = 45_000L)
        assertFalse(
            AutoConnectGuard.shouldAutoJoinHotspot("AirChat_99", "pass1234", true, false, false, false, false, nowMs = 95_000L)
        )
        assertTrue(
            AutoConnectGuard.shouldAutoJoinHotspot("AirChat_99", "pass1234", true, false, false, false, false, nowMs = 106_000L)
        )
        // Reset on success
        AutoConnectGuard.recordHotspotSuccess("AirChat_99")
        assertTrue(
            AutoConnectGuard.shouldAutoJoinHotspot("AirChat_99", "pass1234", true, false, false, false, false, nowMs = 106_001L)
        )
    }

    @Test
    fun lanDialThrottle_andHostTieBreak_workDeterministically() {
        assertFalse(AutoConnectGuard.shouldDialLanIp("127.0.0.1", "192.168.1.10", 1_000L))
        assertFalse(AutoConnectGuard.shouldDialLanIp("192.168.1.10", "192.168.1.10", 1_000L))
        assertTrue(AutoConnectGuard.shouldDialLanIp("192.168.1.20", "192.168.1.10", 1_000L))
        AutoConnectGuard.recordLanDial("192.168.1.20", 1_000L)
        assertFalse(AutoConnectGuard.shouldDialLanIp("192.168.1.20", "192.168.1.10", 5_000L))
        assertTrue(AutoConnectGuard.shouldDialLanIp("192.168.1.20", "192.168.1.10", 17_000L))

        assertTrue(AutoConnectGuard.shouldLocalActAsHost("node_a", "node_b"))
        assertFalse(AutoConnectGuard.shouldLocalActAsHost("node_b", "node_a"))
        assertEquals(300_000L, AutoConnectGuard.backoffForFailures(10))
    }

    @Test
    fun parseShareIdentity_rejectsInvalidIdsAndDecodesValidLinks() {
        assertNull(SavedContactsStore.parseShareIdentity("@rohit"))
        assertNull(SavedContactsStore.parseShareIdentity("airchat://id/bad<script>id?name=X"))
        assertNull(SavedContactsStore.parseShareIdentity("https://example.com/id/123"))

        val link = SavedContactsStore.buildShareIdentityText("node_7f3a", "Ritu Raj", "@ritu_raj")
        val parsed = SavedContactsStore.parseShareIdentity(link)
        assertNotNull(parsed)
        assertEquals("node_7f3a", parsed!!.peerId)
        assertEquals("Ritu Raj", parsed.displayName)
        assertEquals("@ritu_raj", parsed.handle)
    }
}
