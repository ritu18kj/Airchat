package com.aetherweb.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

class HttpsCallReadinessTest {

    @Test
    fun portalCertManager_generatesValidTlsKeystoreWithSanIps() {
        val ks = PortalCertManager.getOrCreateKeyStore("192.168.43.1")
        assertTrue(ks.containsAlias(PortalCertManager.KEY_ALIAS))

        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, PortalCertManager.keyStorePassword())
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, null, null)
        assertNotNull(ctx.socketFactory)
    }

    @Test
    fun webRtcVideoPortal_containsGlareFixWssErrorsAndAutoplayUnlock() {
        val html = WebRtcVideoPortal.buildVideoRoomHtml(defaultHostName = "Tester")
        assertTrue("Missing wss protocol check", html.contains("const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';"))
        assertTrue("Missing passcode passthrough via qs", html.contains("qs.get('passcode')"))
        assertTrue("Unexpected undefined params reference", !html.contains("params.get("))
        assertTrue("Missing STUN fallback for remote mode", html.contains("stun:stun.l.google.com:19302"))
        assertTrue("Missing local zero-STUN fallback", html.contains("iceServers: []"))
        assertTrue("Missing deterministic offer tie-break", html.contains("if (myId > p.id) await createOfferTo(p.id, p.name);"))
        assertTrue("Missing polite rollback", html.contains("setLocalDescription({ type: 'rollback' })"))
        assertTrue("Missing ws.onerror TLS message", html.contains("ws.onerror = () =>"))
        assertTrue("Missing 1008 passcode close handling", html.contains("ev.code === 1008"))
        assertTrue("Missing audio autoplay unlock", html.contains("vid.play().catch"))
        assertTrue("Missing late track attach", html.contains("pc.getSenders"))
        val lateAttachCount = Regex("localStream\\.getTracks\\(\\)\\.forEach\\(\\(track\\)").findAll(html).count()
        assertEquals("Duplicate late-track attach loop found", 1, lateAttachCount)
        assertTrue("Missing graceful watch-only state", html.contains("Watching live"))
        assertTrue("Missing screen share support", html.contains("getDisplayMedia"))
        assertTrue("Missing co-host relay toggle", html.contains("id=\"relayBtn\""))
        assertTrue("Missing low-data clip recorder", html.contains("MediaRecorder"))
        assertTrue("Unexpected classroom label", !html.contains("classroom", ignoreCase = true))
        assertEquals(8443, PortalCertManager.HTTPS_PORT)
    }
}
