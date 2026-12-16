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

/**
 * Tab 2: Pure Local-First Voice & Video Hub.
 *
 * Clean, zero-bloat local communication console:
 * 1. Always-On Local Wi-Fi Walkie-Talkie PTT (with Room Passcode + Hardware AEC + Headset Routing)
 * 2. Local HD Video Call (App-to-App or Browser QR, 0 MB internet) & Multi-Peer Group Voice Room
 * 3. Discovered Wi-Fi Devices with 1-Tap Direct Voice / Video Ring
 * 4. Nearby Mesh Peers & Recent Offline Call History
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallsTabScreen(
    uiState: MeshState,
    callLogs: List<CallLogEntity>,
    onInitiateCall: (nodeId: String, name: String, isVideo: Boolean) -> Unit,
    onOpenVoiceRoom: () -> Unit = {},
    onOpenWebRtcVideo: (remoteMode: Boolean) -> Unit = {},
    onRingRoomPeer: (peer: IntercomRoomPeer, isVideo: Boolean) -> Unit = { _, _ -> }
) {
    val intercomState by IntercomEngine.state.collectAsStateWithLifecycle()
    var showSelectContactSheet by remember { mutableStateOf(false) }
    val timeFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0B141A))) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 88.dp)
        ) {
            // 1. Instant Walkie-Talkie & Local Intercom Console
            item {
                IntercomWalkieCard(
                    uiState = uiState,
                    onRingPeer = onRingRoomPeer,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            // 2. Clean 2-Column Equal-Height Action Row: Local HD Video + Group Voice Room
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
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
                            .fillMaxHeight()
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
                                Icon(Icons.Default.Videocam, contentDescription = "Local HD Video", tint = Color(0xFF25D366), modifier = Modifier.size(20.dp))
                            }
                            Text("Local HD Video", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                            Text("App or Browser QR • 0 MB Wi-Fi", color = Color(0xFF9FB4C0), fontSize = 11.sp, maxLines = 2)
                        }
                    }

                    Surface(
                        onClick = onOpenVoiceRoom,
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF0F242E),
                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("calls_voice_room_row")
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
                                Icon(Icons.Default.RecordVoiceOver, contentDescription = "Group Voice Room", tint = Color(0xFF38BDF8), modifier = Modifier.size(20.dp))
                            }
                            Text("Group Voice Room", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                            Text("Multi-peer live LAN audio", color = Color(0xFF9FB4C0), fontSize = 11.sp, maxLines = 2)
                        }
                    }
                }
            }

            // 3. Discovered Wi-Fi Devices with 1-Tap Direct Voice & Video Ring
            if (intercomState.peers.isNotEmpty()) {
                item {
                    Text(
                        text = "Devices on Wi-Fi (${intercomState.peers.size}) — 1-Tap Ring",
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
                                    text = "${roomPeer.via} • Auto-Hear ${if (roomPeer.autoHear) "ON" else "Muted"}",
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

            // 4. Connected Mesh Peers Quick Bar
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
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF131C21)),
                        border = BorderStroke(1.dp, Color(0xFF1F2C34)),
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
                                text = "Join the same Wi-Fi router or open the Browser QR from Network tab — zero internet needed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = WhatsAppSubtleText
                            )
                        }
                    }
                }
            } else {
                items(uiState.connectedNodes.filter { it.name.isNotBlank() }) { node ->
                    val displayName = uiState.knownUsers[node.id] ?: node.name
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
                                Text(displayName, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.size(7.dp).background(Color(0xFF25D366), CircleShape))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ready for Local Voice & HD Video", fontSize = 12.sp, color = Color(0xFF8696A0))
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

            // 5. Recent Offline Calls
            item {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Recent Calls",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }

            if (callLogs.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.Call,
                            contentDescription = null,
                            tint = Color(0xFF8696A0),
                            modifier = Modifier.size(38.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "No recent call history",
                            color = Color(0xFF8696A0),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Local Wi-Fi voice & video calls appear here.",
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
                                .size(46.dp)
                                .background(Color(0xFF1F2C34), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = log.peerName.take(1).uppercase().ifBlank { "P" },
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = Color.White
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = log.peerName.ifBlank { "Nearby Device" },
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (log.callType == "MISSED") Color(0xFFEA4335) else Color.White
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
                                Text(text = "$dateStr$durStr", fontSize = 12.5.sp, color = Color(0xFF8696A0))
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
                    HorizontalDivider(color = Color(0xFF1F2C34))
                }
            }
        }

        FloatingActionButton(
            onClick = { showSelectContactSheet = true },
            containerColor = Color(0xFF25D366),
            contentColor = Color.Black,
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
                containerColor = Color(0xFF131C21),
                title = { Text("Ring a Nearby Device", color = Color.White, fontWeight = FontWeight.Bold) },
                text = {
                    if (intercomState.peers.isEmpty() && uiState.connectedNodes.isEmpty()) {
                        Text("No peers on Wi-Fi yet. Join the same Wi-Fi router or open Browser QR from the Network tab.", color = Color(0xFF8696A0))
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
                                        Text(roomPeer.roomLabel, color = Color.White, fontWeight = FontWeight.SemiBold)
                                        Text("1-Tap Local HD Video (0 MB)", fontSize = 12.sp, color = Color(0xFF8696A0))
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
                                        Text(name, color = Color.White, fontWeight = FontWeight.SemiBold)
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
                        Text("Cancel", color = WhatsAppSubtleText)
                    }
                }
            )
        }
    }
}
