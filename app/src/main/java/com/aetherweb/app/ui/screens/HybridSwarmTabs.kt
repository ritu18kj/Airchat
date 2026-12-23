package com.aetherweb.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aetherweb.app.HotspotInfo
import com.aetherweb.app.beacon.CrowdBeaconStats
import com.aetherweb.app.beacon.CrowdDropBeaconCodec
import com.aetherweb.app.beacon.DataMuleManager
import com.aetherweb.app.beacon.MuleCapsule
import com.aetherweb.app.beacon.MulePriority
import com.aetherweb.app.beacon.RfRangeCoach
import com.aetherweb.app.hybrid.HceState
import com.aetherweb.app.hybrid.LanPeer
import com.aetherweb.app.hybrid.NetworkFabricPolicy
import com.aetherweb.app.hybrid.NetworkFabricState
import com.aetherweb.app.swarm.ActiveSwarmState
import com.aetherweb.app.swarm.RelayStatus
import com.aetherweb.app.swarm.SwarmBenchmarkReport
import com.aetherweb.app.swarm.SwarmChunkSource
import com.aetherweb.app.swarm.SwarmTransferEngine
import java.util.Locale

@Composable
fun ZeroQrConnectTab(
    fabric: NetworkFabricState,
    hceState: HceState,
    hotspotInfo: HotspotInfo,
    roomPin: String,
    lanPeers: List<LanPeer>,
    lanRunning: Boolean,
    relayStatus: RelayStatus,
    onToggleLan: () -> Unit,
    onRotatePin: () -> Unit,
    onDropLinkArm: (String) -> Unit,
    onWifiTapArm: (String, String) -> Unit,
    onHceDisarm: () -> Unit
) {
    val context = LocalContext.current
    val dualUrl = remember(fabric.wifiIp, relayStatus.relayUrl, roomPin) {
        NetworkFabricPolicy.buildDualDropLink(
            lanIp = fabric.wifiIp,
            port = 8080,
            dropId = SwarmTransferEngine.activeState.value.manifest?.dropId ?: "room",
            relayBaseUrl = relayStatus.relayUrl.ifBlank { null },
            roomHint = roomPin
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Nearby Devices on Same Wi-Fi
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            "Nearby Devices",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.sp
                        )
                        Text(
                            "Automatically finds people on the same Wi-Fi — no QR needed",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.5.sp
                        )
                    }
                    Switch(
                        checked = lanRunning,
                        onCheckedChange = { onToggleLan() },
                        modifier = Modifier.testTag("zero_qr_lan_switch")
                    )
                }
                if (lanPeers.isEmpty()) {
                    Text(
                        text = if (lanRunning) "Looking for AirChat devices nearby..." else "Turn on to find friends on this Wi-Fi automatically.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                } else {
                    lanPeers.forEach { peer ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        peer.name,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "Ready to connect",
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 11.sp
                                    )
                                }
                                Icon(
                                    Icons.Default.Wifi,
                                    contentDescription = "Connected on Wi-Fi",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Tap Phones Together (NFC)
        if (fabric.nfcPresent) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Tap Phones to Join",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp
                    )
                    Text(
                        text = when {
                            !fabric.nfcHceSupported -> "This phone doesn't support tap-to-join. Use the share link below."
                            !fabric.nfcEnabled -> "Turn on NFC in phone settings to tap phones back-to-back."
                            hceState.armed -> "Hold another phone near the back of yours to join."
                            else -> "Hold phones back-to-back to share this room or hotspot."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (hotspotInfo.isActive && hotspotInfo.ssid.isNotBlank()) {
                                    onWifiTapArm(hotspotInfo.ssid, hotspotInfo.password)
                                } else {
                                    onDropLinkArm(dualUrl)
                                }
                                Toast.makeText(context, "Ready — tap phones now", Toast.LENGTH_SHORT).show()
                            },
                            enabled = fabric.nfcHceSupported && fabric.nfcEnabled,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("zero_qr_nfc_arm_button")
                        ) {
                            Icon(Icons.Default.Nfc, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (hotspotInfo.isActive) "Share Wi-Fi by Tap" else "Share Link by Tap", fontSize = 12.5.sp)
                        }
                        if (hceState.armed) {
                            OutlinedButton(
                                onClick = onHceDisarm,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("zero_qr_nfc_disarm_button")
                            ) {
                                Text("Stop", fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }
        }

        // 3. Share Link & Room PIN
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Share Link & Room PIN",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp
                )
                Text(
                    text = "Works on any iPhone, Android, or laptop browser — no app install needed.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Room PIN", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                        Text(
                            text = roomPin,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRotatePin,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("zero_qr_rotate_pin_button")
                        ) {
                            Text("New PIN", fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("AirChat Link", dualUrl))
                                Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("zero_qr_copy_link_button")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Copy Link", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SwarmDropTab(
    swarmState: ActiveSwarmState,
    lastFountainReceivedBytes: Int? = null,
    relayStatus: RelayStatus,
    lastBench: SwarmBenchmarkReport?,
    onPickFile: () -> Unit,
    onRunBenchmark: () -> Unit,
    onBroadcastFountain: () -> Unit,
    onConnectRelay: (String, String, String) -> Unit,
    onDisconnectRelay: () -> Unit
) {
    var relayUrlInput by remember { mutableStateOf(relayStatus.relayUrl) }
    var roomIdInput by remember { mutableStateOf(relayStatus.roomId) }
    var roomPassInput by remember { mutableStateOf("") }
    var showAdvancedShare by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Clean One-Tap File Drop
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Send Any File or Video",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp
                )
                Text(
                    "Original quality, zero compression. Works for large videos, photos, PDFs, and APKs.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
                Button(
                    onClick = onPickFile,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("swarm_pick_file_button")
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Choose File to Share", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }

                swarmState.manifest?.let { m ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val sizeLabel = if (m.totalSize >= 1024L * 1024L) {
                                String.format(Locale.US, "%.1f MB", m.totalSize / (1024.0 * 1024.0))
                            } else {
                                "${(m.totalSize / 1024L).coerceAtLeast(1L)} KB"
                            }
                            Text(
                                text = m.fileName,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Ready to share • $sizeLabel" +
                                    if (swarmState.deltaSavingsPercent > 0) " • Saved ${swarmState.deltaSavingsPercent}% already on device" else "",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (swarmState.chunkSources.isNotEmpty()) {
                                val pct = if (swarmState.totalChunks > 0) {
                                    swarmState.completedChunks.toFloat() / swarmState.totalChunks.toFloat()
                                } else 1f
                                LinearProgressIndicator(
                                    progress = { pct.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.outlineVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Remote Chat & Link Sharing (Internet)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Connect Over Internet (Optional)",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp
                )
                Text(
                    text = if (relayStatus.connected) "Connected privately — messages are end-to-end encrypted"
                    else "Chat and share links with friends outside Wi-Fi range using a private room code.",
                    color = if (relayStatus.connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp
                )
                OutlinedTextField(
                    value = relayUrlInput,
                    onValueChange = { relayUrlInput = it },
                    label = { Text("Server address (wss://…)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("swarm_relay_url_input")
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = roomIdInput,
                        onValueChange = { roomIdInput = it },
                        label = { Text("Room Name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("swarm_relay_room_input")
                    )
                    OutlinedTextField(
                        value = roomPassInput,
                        onValueChange = { roomPassInput = it },
                        label = { Text("Secret Code") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("swarm_relay_pin_input")
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onConnectRelay(relayUrlInput, roomIdInput.ifBlank { "global-drop" }, roomPassInput) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("swarm_relay_connect_button")
                    ) {
                        Text("Connect", fontSize = 12.5.sp)
                    }
                    if (relayStatus.connected) {
                        OutlinedButton(
                            onClick = onDisconnectRelay,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("swarm_relay_disconnect_button")
                        ) {
                            Text("Disconnect", fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }

        // 3. Collapsed Developer / Lab Tools (FastCDC matrix, Fountain UDP, Benchmark)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvancedShare = !showAdvancedShare }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("swarm_advanced_toggle"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Advanced Sharing Tools",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        if (showAdvancedShare) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AnimatedVisibility(visible = showAdvancedShare) {
                    Column(
                        Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        swarmState.manifest?.let { m ->
                            Text(
                                text = "${m.chunks.size} FastCDC chunks • root ${m.rootHashHex.take(12)}…",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (swarmState.chunkSources.isNotEmpty()) {
                            val sample = swarmState.chunkSources.take(48)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                sample.forEach { src ->
                                    val c = when (src) {
                                        SwarmChunkSource.LAN_DIRECT, SwarmChunkSource.DELTA_REUSED -> MaterialTheme.colorScheme.primary
                                        SwarmChunkSource.INTERNET_RELAY -> MaterialTheme.colorScheme.secondary
                                        SwarmChunkSource.PEER_SWAP, SwarmChunkSource.FOUNTAIN_UDP -> Color(0xFF14B8A6)
                                        SwarmChunkSource.PENDING -> MaterialTheme.colorScheme.outlineVariant
                                    }
                                    Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(3.dp)).background(c))
                                }
                            }
                            Text(
                                text = "Emerald: LAN/Cached • Blue: Internet E2EE • Teal: Peer Swap/Fountain",
                                fontSize = 9.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (lastFountainReceivedBytes != null) {
                            Text(
                                text = "Fountain UDP RX: recovered $lastFountainReceivedBytes B live",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = Color(0xFF14B8A6),
                                modifier = Modifier.testTag("swarm_fountain_rx_note")
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onBroadcastFountain,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("swarm_fountain_button")
                            ) {
                                Text("Group Broadcast", fontSize = 11.5.sp)
                            }
                            Button(
                                onClick = onRunBenchmark,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("swarm_benchmark_button")
                            ) {
                                Text("Speed Test", fontSize = 11.5.sp)
                            }
                        }
                        lastBench?.let { b ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.background,
                                modifier = Modifier.fillMaxWidth().testTag("swarm_benchmark_result")
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = "1→1: ${b.sequential1to1Ms}ms • 4-peer swarm: ${b.swarm4PeerMs}ms (${String.format(Locale.US, "%.2f", b.speedupFactor)}× faster)",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Text(
                                        text = "33% loss recovery: ${if (b.fountainRecoveredUnderLoss) "OK" else "Failed"} • Delta saved: ${b.fastCdcDeltaSavingsPct}%",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CrowdBeaconTab(
    muleCapsules: List<MuleCapsule>,
    muleManager: DataMuleManager,
    rfCoach: RfRangeCoach,
    relayConnected: Boolean,
    beaconStats: CrowdBeaconStats = CrowdBeaconStats(),
    onBroadcastBle: (String, (Int) -> Unit) -> Unit = { _, _ -> }
) {
    var sosInput by remember { mutableStateOf("SOS: Meet near main gate") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var sampleRssi by remember { mutableIntStateOf(-86) }
    var coachReport by remember { mutableStateOf(rfCoach.snapshot()) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Simple Offline SOS Broadcast
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Send Offline SOS",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp
                )
                Text(
                    text = "Sends a short alert to nearby AirChat phones when there is no mobile signal or Wi-Fi.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = sosInput,
                    onValueChange = { if (it.length <= 200) sosInput = it },
                    label = { Text("Short alert message") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("beacon_message_input")
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onBroadcastBle(sosInput) {
                                statusMessage = "Alert sent to nearby phones."
                            }
                        },
                        enabled = sosInput.isNotBlank(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("beacon_broadcast_ble_button")
                    ) {
                        Icon(Icons.Default.Campaign, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Send SOS", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            val enc = sosInput.toByteArray(Charsets.UTF_8)
                            muleManager.enqueue("sos-room", sosInput, enc, priority = MulePriority.SOS)
                            statusMessage = "Saved — will send automatically when a connection appears."
                        },
                        enabled = sosInput.isNotBlank(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("beacon_queue_mule_button")
                    ) {
                        Text("Save for Later", fontSize = 12.sp)
                    }
                }
                statusMessage?.let { msg ->
                    Text(msg, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // 2. Waiting / Queued Messages
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Waiting to Send (${muleCapsules.size})",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp
                    )
                    TextButton(
                        onClick = {
                            if (relayConnected) {
                                muleManager.flushToBridge { SwarmTransferEngine.relayClient.sendEncrypted(it.encryptedBytes) }
                            } else {
                                muleManager.pruneExpired()
                            }
                        },
                        modifier = Modifier.testTag("mule_flush_button")
                    ) {
                        Text(if (relayConnected) "Send Now" else "Clear Old", fontSize = 12.sp)
                    }
                }
                if (muleCapsules.isEmpty()) {
                    Text(
                        "Nothing waiting. Important offline messages stay saved safely here until someone nearby or an internet link appears.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp
                    )
                } else {
                    muleCapsules.take(5).forEach { cap ->
                        Text(
                            text = "• ${cap.payloadPreview}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 3. Collapsed Signal & Radio Diagnostics (RF slider, Test Loss, TX/RX counters)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showDiagnostics = !showDiagnostics }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("beacon_diagnostics_toggle"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Sensors, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Signal & Radio Diagnostics",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        if (showDiagnostics) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AnimatedVisibility(visible = showDiagnostics) {
                    Column(
                        Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Radio Slices: TX ${beaconStats.txSlices} • RX ${beaconStats.rxSlices} • Recovered ${beaconStats.reassembledCapsules}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("beacon_live_stats_text")
                        )
                        OutlinedButton(
                            onClick = {
                                val bytes = sosInput.toByteArray(Charsets.UTF_8)
                                val key = "airchat-beacon-demo".toByteArray(Charsets.UTF_8)
                                val slices = CrowdDropBeaconCodec.encodeCapsule(bytes, key)
                                val reassembler = CrowdDropBeaconCodec.Reassembler()
                                var decoded: ByteArray? = null
                                for ((idx, s) in slices.withIndex()) {
                                    if (idx == 0) continue
                                    decoded = reassembler.offerWire(s.encode()) ?: decoded
                                }
                                statusMessage = if (decoded?.contentEquals(bytes) == true) {
                                    "Recovery check passed (${slices.size} slices, dropped #0)."
                                } else {
                                    "Recovery incomplete."
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("beacon_encode_test_button")
                        ) {
                            Text("Test Packet-Loss Recovery", fontSize = 12.sp)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            "Signal Coach: $sampleRssi dBm • ${coachReport.trend.label}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Slider(
                            value = sampleRssi.toFloat(),
                            onValueChange = {
                                sampleRssi = it.toInt()
                                coachReport = rfCoach.recordRssi(sampleRssi)
                            },
                            valueRange = -108f..-40f,
                            modifier = Modifier.testTag("rf_coach_rssi_slider")
                        )
                        Text(coachReport.advice, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
