package com.aetherweb.app

import com.aetherweb.app.hybrid.AutoPilotRouter
import com.aetherweb.app.hybrid.AutoRouteContext
import com.aetherweb.app.hybrid.FallbackAction
import com.aetherweb.app.hybrid.RouteChannel
import com.aetherweb.app.hybrid.SavedContactsStore
import com.aetherweb.app.hybrid.SendMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AutoPilotV1Test {

    @Test
    fun autoPilotPrefersWifiLanThenBleThenRelay() {
        val lan = AutoPilotRouter.plan(
            AutoRouteContext(hasWifiLanPeers = true, hasHotspotClients = false, hasInternetRelay = true, hasBlePeers = true)
        )
        assertEquals(RouteChannel.WIFI_LAN, lan.primary)
        assertEquals("Nearby", lan.statusWord)
        assertTrue(lan.isReachableNow)
        assertEquals(FallbackAction.NONE, lan.fallbackAction)

        val bleOnly = AutoPilotRouter.plan(
            AutoRouteContext(hasWifiLanPeers = false, hasHotspotClients = false, hasInternetRelay = true, hasBlePeers = true)
        )
        assertEquals(RouteChannel.BLE_MESH, bleOnly.primary)
        assertTrue(bleOnly.fallbacks.contains(RouteChannel.INTERNET_RELAY))

        val fileRemote = AutoPilotRouter.plan(
            AutoRouteContext(hasWifiLanPeers = false, hasHotspotClients = false, hasInternetRelay = true, hasBlePeers = true, isLargeFile = true)
        )
        assertEquals(RouteChannel.INTERNET_RELAY, fileRemote.primary)
        assertEquals("Online", fileRemote.statusWord)
    }

    @Test
    fun autoPilotLongRangeAndFallbackWorkAutomatically() {
        val offlineBoost = AutoPilotRouter.plan(
            AutoRouteContext(
                hasWifiLanPeers = false,
                hasHotspotClients = false,
                hasInternetRelay = false,
                hasBlePeers = false,
                mode = SendMode.LONG_RANGE
            )
        )
        assertFalse(offlineBoost.isReachableNow)
        assertEquals("Long-Range", offlineBoost.statusWord)
        assertTrue(offlineBoost.shouldSliceBeacon)
        assertTrue(offlineBoost.shouldQueueMule)
        assertEquals(FallbackAction.SHARE_QR_OR_HOTSPOT, offlineBoost.fallbackAction)

        val nearbyOnly = AutoPilotRouter.plan(
            AutoRouteContext(
                hasWifiLanPeers = false,
                hasHotspotClients = false,
                hasInternetRelay = true,
                hasBlePeers = false,
                mode = SendMode.NEARBY_ONLY
            )
        )
        assertEquals(RouteChannel.NONE, nearbyOnly.primary)
        assertFalse(nearbyOnly.isReachableNow)
        assertEquals(FallbackAction.SHARE_QR_OR_HOTSPOT, nearbyOnly.fallbackAction)
    }

    @Test
    fun savedContactsFollowPersistAndParseIdentityLinks() {
        SavedContactsStore.resetForTest()
        val temp = File.createTempFile("airchat_contacts_", ".txt")
        try {
            SavedContactsStore.attachPersistenceFile(temp)
            assertEquals("@alice_smith", SavedContactsStore.normalizeHandle("  @Alice Smith!! "))
            assertEquals("", SavedContactsStore.normalizeHandle("   "))

            val saved = SavedContactsStore.followOrUpdate("nodeA1B2", "Alice Smith", "@Alice Smith")
            assertTrue(SavedContactsStore.isFollowing("nodeA1B2"))
            assertEquals("@alice_smith", saved.handle)
            assertNotNull(SavedContactsStore.findByHandle("alice_smith"))

            val link = SavedContactsStore.buildShareIdentityText("nodeA1B2", "Alice Smith", "@alice_smith")
            val parsed = SavedContactsStore.parseShareIdentity(link)
            assertNotNull(parsed)
            assertEquals("nodeA1B2", parsed!!.peerId)
            assertEquals("Alice Smith", parsed.displayName)
            assertEquals("@alice_smith", parsed.handle)
            assertNull(SavedContactsStore.parseShareIdentity("https://example.com"))

            // Reload from disk in clean store
            SavedContactsStore.resetForTest()
            SavedContactsStore.attachPersistenceFile(temp)
            assertTrue(SavedContactsStore.isFollowing("nodeA1B2"))
            assertEquals(1, SavedContactsStore.contacts.value.size)

            SavedContactsStore.unfollow("nodeA1B2")
            assertFalse(SavedContactsStore.isFollowing("nodeA1B2"))
        } finally {
            SavedContactsStore.resetForTest()
            temp.delete()
            File(temp.parentFile, "${temp.name}.tmp").delete()
        }
    }
}
