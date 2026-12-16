package com.aetherweb.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.aetherweb.app.ui.components.IncomingRoomRingOverlay
import com.aetherweb.app.ui.screens.CallsTabScreen
import com.aetherweb.app.ui.screens.NetworkTabScreen
import com.aetherweb.app.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ReadmeScreenshotsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @After
    fun tearDown() {
        IntercomEngine.stop()
    }

    @Test
    fun capture01_NetworkBrowserQr() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        IntercomEngine.init(ctx, "Studio Desk")
        IntercomEngine.setRoomLabel(ctx, "Studio Desk")
        IntercomEngine.setRoomPasscode(ctx, "7742")

        val sampleUiState = MeshState(
            localUserName = "Studio Desk",
            isWifiConnected = true,
            hotspotIp = "192.168.1.14",
            connectedNodes = listOf(
                MeshNode(id = "laptop", name = "Work Laptop (Side-Rail)", signalStrength = 99),
                MeshNode(id = "peer2", name = "Alex Pixel 9", signalStrength = 96)
            )
        )

        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            MyApplicationTheme {
                NetworkTabScreen(
                    uiState = sampleUiState,
                    onToggleHotspot = {},
                    onShareFileClick = {},
                    onShowFileQr = {}
                )
            }
        }
        composeTestRule.mainClock.advanceTimeBy(400L)
        composeTestRule.onRoot().captureRoboImage("../docs/screenshots/01_network_browser_qr.png")
    }

    @Test
    fun capture02_VoiceVideoHub() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        IntercomEngine.init(ctx, "Studio Desk")
        IntercomEngine.setRoomLabel(ctx, "Studio Desk")
        IntercomEngine.setRoomPasscode(ctx, "7742")

        val sampleUiState = MeshState(
            localUserName = "Studio Desk",
            isWifiConnected = true,
            hotspotIp = "192.168.1.14",
            connectedNodes = listOf(
                MeshNode(id = "peer2", name = "Alex Pixel 9", signalStrength = 98),
                MeshNode(id = "peer3", name = "Lab Tablet", signalStrength = 95)
            ),
            knownUsers = mapOf(
                "peer2" to "Alex Pixel 9",
                "peer3" to "Lab Tablet"
            )
        )

        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            MyApplicationTheme {
                CallsTabScreen(
                    uiState = sampleUiState,
                    callLogs = emptyList(),
                    onInitiateCall = { _, _, _ -> }
                )
            }
        }
        composeTestRule.mainClock.advanceTimeBy(400L)
        composeTestRule.onRoot().captureRoboImage("../docs/screenshots/02_voice_video_hub.png")
    }

    @Test
    fun capture03_IncomingRoomRing() {
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            MyApplicationTheme {
                IncomingRoomRingOverlay(
                    call = IncomingRoomCall(
                        callId = "call_demo01",
                        fromId = "peer2",
                        fromRoom = "Alex Pixel 9",
                        hostIp = "192.168.1.22",
                        roomSlug = "room_demo01",
                        isVideo = true
                    ),
                    onAccept = {},
                    onDecline = {}
                )
            }
        }
        composeTestRule.mainClock.advanceTimeBy(350L)
        composeTestRule.onRoot().captureRoboImage("../docs/screenshots/03_incoming_room_ring.png")
    }
}
