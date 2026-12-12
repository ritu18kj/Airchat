package com.aetherweb.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aetherweb.app.*
import com.aetherweb.app.data.CallLogEntity
import com.aetherweb.app.ui.components.IntercomWalkieCard
import com.aetherweb.app.ui.components.WhatsAppGreen
import com.aetherweb.app.ui.components.WhatsAppSubtleText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallsTabScreen(
    uiState: MeshState,
    callLogs: List<CallLogEntity>,
    onInitiateCall: (nodeId: String, name: String, isVideo: Boolean) -> Unit,
    onOpenVoiceRoom: () -> Unit = {},
    onOpenVisualAssist: (peerName: String?) -> Unit = {},
    onOpenWebRtcVideo: (remoteMode: Boolean) -> Unit = {},
    onRingRoomPeer: (peer: IntercomRoomPeer, isVideo: Boolean) -> Unit = { _, _ -> },
    onOpenFamilySetup: () -> Unit = {}
) {
    val context = LocalContext.current
    val intercomState by IntercomEngine.state.collectAsStateWithLifecycle()
    val familyHubState by FamilyHubManager.state.collectAsStateWithLifecycle()
    val dataGuard by CellularBridgeClient.guardState.collectAsStateWithLifecycle()

    var showSelectContactSheet by remember { mutableStateOf(false) }
    val timeFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 88.dp)
        ) {
            // 1. Instant 3-Floor Walkie-Talkie & Room Intercom Console (Background Always-Ready)
            item {
                IntercomWalkieCard(
                    uiState = uiState,
                    onRingPeer = onRingRoomPeer,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            // 2. Crisp 2-Column Video Row: Browser/Offline HD Video + 1-Bar 10k Visual Assist
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        onClick = { onOpenWebRtcVideo(false) },
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF0F261F),
                        border = BorderStroke(1.dp, Color(0xFF25D366).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("calls_hd_video_room_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF25D366).copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Videocam, contentDescription = "HD Video Call", tint = Color(0xFF25D366), modifier = Modifier.size(20.dp))
                            }
                            Text("HD Video Room", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                            Text("Phone & Browser (0 MB Wi-Fi or PIN)", color = Color(0xFF9FB4C0), fontSize = 11.sp, maxLines = 2)
                        }
                    }

                    Surface(
                        onClick = { onOpenVisualAssist(null) },
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF0F242E),
                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("calls_visual_assist_hero")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF38BDF8).copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Draw, contentDescription = "10 kbps Visual Assist", tint = Color(0xFF38BDF8), modifier = Modifier.size(20.dp))
                            }
                            Text("10k Visual Assist", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                            Text("1-bar 25 KB snap + live draw", color = Color(0xFF9FB4C0), fontSize = 11.sp, maxLines = 2)
                        }
                    }
                }
            }

            // 3. One-SIM Family Hub Card + Quick 15s Building Setup Trigger
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF102028),
                    border = BorderStroke(
                        1.dp,
                        if (familyHubState.isHubModeEnabled || familyHubState.hasDiscoveredLocalHub) {
                            Color(0xFF38BDF8).copy(alpha = 0.6f)
                        } else {
                            Color(0xFF23323B)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .testTag("calls_family_sim_hub_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF38BDF8).copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.SimCard, contentDescription = "Family SIM Hub", tint = Color(0xFF38BDF8), modifier = Modifier.size(19.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (familyHubState.hasDiscoveredLocalHub && !familyHubState.isHubModeEnabled) {
                                        "Linked to ${familyHubState.discoveredHubName} Hub"
                                    } else {
                                        "1-SIM Family Hub"
                                    },
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp
                                )
                                Text(
                                    text = if (familyHubState.isHubModeEnabled) {
                                        "Serving ₹0-SIM family phones • ${dataGuard.usedKb} KB / ${dataGuard.budgetCapMb} MB cap"
                                    } else if (familyHubState.hasDiscoveredLocalHub) {
                                        "This ₹0-SIM phone can reach long-distance via your family's 1 SIM"
                                    } else {
                                        "Pay for 1 SIM, not 4 — zero background drain"
                                    },
                                    color = WhatsAppSubtleText,
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = familyHubState.isHubModeEnabled,
                                onCheckedChange = { FamilyHubManager.setHubModeEnabled(context, it) },
                                modifier = Modifier.testTag("calls_family_hub_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (familyHubState.isHubModeEnabled) {
                                    "Forwarded: ${familyHubState.proxiedMessagesCount} packets"
                                } else {
                                    "Mode: ${familyHubState.selectedScenario.replaceFirstChar { it.uppercase() }}"
                                },
                                color = Color(0xFF38BDF8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            TextButton(
                                onClick = onOpenFamilySetup,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("calls_reopen_setup_btn")
                            ) {
                                Icon(Icons.Default.Tune, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("15s Room Setup", color = WhatsAppGreen, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 4. Discovered House / Hotel Rooms with 1-Tap Direct Video & Voice Ring!
            if (intercomState.peers.isNotEmpty()) {
                item {
                    Text(
                        text = "Rooms on Wi-Fi (${intercomState.peers.size}) — 1-Tap Ring",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color(0xFF38BDF8),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                }
                items(intercomState.peers, key = { it.id }) { roomPeer ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF131C21),
                        border = BorderStroke(1.dp, Color(0xFF1F2C34)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(Color(0xFF38BDF8).copy(alpha = 0.16f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = roomPeer.roomLabel.take(1).uppercase(),
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF38BDF8),
                                    fontSize = 17.sp
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(roomPeer.roomLabel, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(
                                    text = if (roomPeer.isHub) "1-SIM Family Hub • ${roomPeer.ip}" else "${roomPeer.via} • Auto-Hear ${if (roomPeer.autoHear) "ON" else "Muted"}",
                                    color = WhatsAppSubtleText,
                                    fontSize = 11.5.sp
                                )
                            }
                            IconButton(
                                onClick = { onRingRoomPeer(roomPeer, false) },
                                modifier = Modifier.testTag("room_ring_voice_${roomPeer.id}")
                            ) {
                                Icon(Icons.Default.Call, contentDescription = "Ring ${roomPeer.roomLabel}", tint = WhatsAppGreen)
                            }
                            IconButton(
                                onClick = { onRingRoomPeer(roomPeer, true) },
                                modifier = Modifier.testTag("room_ring_video_${roomPeer.id}")
                            ) {
                                Icon(Icons.Default.Videocam, contentDescription = "Video Call ${roomPeer.roomLabel}", tint = WhatsAppGreen)
                            }
                        }
                    }
                }
            }

            // 5. Live Group Voice Room Entry (consolidated inside Calls tab)
            item {
                Surface(
                    onClick = onOpenVoiceRoom,
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF131C21),
                    border = BorderStroke(1.dp, Color(0xFF25D366).copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 12.dp)
                        .testTag("calls_voice_room_row")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF25D366).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = "Voice Room", tint = Color(0xFF25D366), modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Group Voice Room",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "Open",
                            color = Color(0xFF25D366),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // Connected Mesh Peers Quick Bar
            item {
                Text(
                    text = "Nearby Mesh (${uiState.connectedNodes.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color(0xFF25D366),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            }

            if (uiState.connectedNodes.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Sensors,
                                contentDescription = null,
                                tint = Color(0xFF8696A0),
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Connect phones to the same Wi-Fi router or hotspot to see rooms & peers.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(uiState.connectedNodes.filter { it.name.isNotBlank() }) { node ->
                    val displayName = uiState.knownUsers[node.id] ?: node.name
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(Color(0xFF25D366).copy(alpha = 0.15f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = displayName.take(1).uppercase(),
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF25D366),
                                    fontSize = 18.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(displayName, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.size(7.dp).background(Color(0xFF25D366), CircleShape))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Available for HD Voice & Video", fontSize = 12.sp, color = Color(0xFF8696A0))
                                }
                            }
                            IconButton(
                                onClick = { onInitiateCall(node.id, displayName, false) },
                                modifier = Modifier.testTag("quick_call_btn_${node.id}")
                            ) {
                                Icon(Icons.Default.Call, contentDescription = "Audio Call", tint = Color(0xFF25D366))
                            }
                            IconButton(
                                onClick = { onOpenWebRtcVideo(false) },
                                modifier = Modifier.testTag("quick_video_btn_${node.id}")
                            ) {
                                Icon(Icons.Default.Videocam, contentDescription = "HD Video Call with $displayName", tint = Color(0xFF25D366))
                            }
                        }
                    }
                }
            }

            // Recent Calls Section
            item {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Recent Calls",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            if (callLogs.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.PhoneCallback,
                            contentDescription = null,
                            tint = Color(0xFF8696A0),
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No recent call history",
                            color = Color(0xFF8696A0),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Calls made over offline Wi-Fi will appear here.",
                            color = Color(0xFF8696A0).copy(alpha = 0.7f),
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                items(callLogs) { log ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onInitiateCall(log.peerId, log.peerName, log.isVideo) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = log.peerName.take(1).uppercase().ifBlank { "P" },
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = log.peerName.ifBlank { "Nearby Peer" },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (log.callType == "MISSED") Color(0xFFEA4335) else MaterialTheme.colorScheme.onSurface
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                when (log.callType) {
                                    "INCOMING" -> Icon(Icons.AutoMirrored.Filled.CallReceived, contentDescription = "Incoming", tint = Color(0xFF25D366), modifier = Modifier.size(15.dp))
                                    "OUTGOING" -> Icon(Icons.AutoMirrored.Filled.CallMade, contentDescription = "Outgoing", tint = Color(0xFF25D366), modifier = Modifier.size(15.dp))
                                    else -> Icon(Icons.AutoMirrored.Filled.CallMissed, contentDescription = "Missed", tint = Color(0xFFEA4335), modifier = Modifier.size(15.dp))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                val dateStr = timeFormat.format(Date(log.timestamp))
                                val durStr = if (log.durationSeconds > 0) " • ${log.durationSeconds / 60}m ${log.durationSeconds % 60}s" else ""
                                Text(text = "$dateStr$durStr", fontSize = 13.sp, color = Color(0xFF8696A0))
                            }
                        }
                        IconButton(onClick = { onInitiateCall(log.peerId, log.peerName, log.isVideo) }) {
                            Icon(
                                imageVector = if (log.isVideo) Icons.Default.Videocam else Icons.Default.Call,
                                contentDescription = "Call back",
                                tint = Color(0xFF25D366)
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                }
            }
        }

        FloatingActionButton(
            onClick = { showSelectContactSheet = true },
            containerColor = Color(0xFF25D366),
            contentColor = Color.White,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(24.dp)
                .testTag("fab_new_call")
        ) {
            Icon(Icons.Default.Call, contentDescription = "New Call", modifier = Modifier.size(24.dp))
        }

        if (showSelectContactSheet) {
            AlertDialog(
                onDismissRequest = { showSelectContactSheet = false },
                title = { Text("Ring a Room or Contact", fontWeight = FontWeight.Bold) },
                text = {
                    if (intercomState.peers.isEmpty() && uiState.connectedNodes.isEmpty()) {
                        Text("No rooms or peers detected yet. Connect another phone to the same Wi-Fi router or hotspot.", color = Color(0xFF8696A0))
                    } else {
                        Column {
                            intercomState.peers.forEach { roomPeer ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showSelectContactSheet = false
                                            onRingRoomPeer(roomPeer, true)
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier.size(40.dp).background(Color(0xFF38BDF8).copy(alpha = 0.2f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(roomPeer.roomLabel.take(1).uppercase(), color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(roomPeer.roomLabel, fontWeight = FontWeight.SemiBold)
                                        Text("1-Tap HD Video Call (0 MB)", fontSize = 12.sp, color = Color(0xFF8696A0))
                                    }
                                    Icon(Icons.Default.Videocam, contentDescription = null, tint = Color(0xFF25D366))
                                }
                            }
                            uiState.connectedNodes.forEach { peer ->
                                val name = uiState.knownUsers[peer.id] ?: peer.name
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showSelectContactSheet = false
                                            onInitiateCall(peer.id, name, false)
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier.size(40.dp).background(Color(0xFF25D366).copy(alpha = 0.2f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(name.take(1).uppercase(), color = Color(0xFF25D366), fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(name, fontWeight = FontWeight.SemiBold)
                                        Text("Direct Wi-Fi Call", fontSize = 12.sp, color = Color(0xFF8696A0))
                                    }
                                    Icon(Icons.Default.Call, contentDescription = null, tint = Color(0xFF25D366))
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSelectContactSheet = false }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}
