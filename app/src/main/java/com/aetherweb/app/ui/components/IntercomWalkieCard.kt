package com.aetherweb.app.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aetherweb.app.IntercomEngine
import com.aetherweb.app.IntercomRoomPeer
import com.aetherweb.app.MeshState

/**
 * Tactile 3-Floor House / Hotel / Neighbor Walkie-Talkie & Intercom Console.
 *
 * - Runs inside MeshForegroundService so locked phones still speak out loud across floors
 * - Press & Hold to transmit live 16 kHz voice (<200 ms) across Wi-Fi router LAN or Hotspot
 * - Auto-discovers rooms by name via mDNS + UDP Multicast + direct unicast fallback
 * - 1-Tap direct Video / Audio Ringing right from any discovered floor or room
 */
@Composable
fun IntercomWalkieCard(
    uiState: MeshState,
    onRingPeer: (peer: IntercomRoomPeer, isVideo: Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val intercom by IntercomEngine.state.collectAsStateWithLifecycle()
    var showRenameDialog by remember { mutableStateOf(false) }
    var roomDraft by remember(intercom.roomLabel) { mutableStateOf(intercom.roomLabel) }

    LaunchedEffect(Unit) {
        IntercomEngine.init(context, uiState.localUserName)
        IntercomEngine.start(context)
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(context, "Microphone permission needed for Walkie-Talkie", Toast.LENGTH_SHORT).show()
        }
    }

    val isReceiving = !intercom.activeIncomingRoom.isNullOrBlank()
    val borderAccent by animateColorAsState(
        targetValue = when {
            intercom.isTalking -> WhatsAppGreen
            isReceiving -> Color(0xFF38BDF8)
            else -> Color(0xFF25D366).copy(alpha = 0.42f)
        },
        label = "intercom_border"
    )
    val pttBg by animateColorAsState(
        targetValue = when {
            intercom.isTalking -> WhatsAppGreen
            isReceiving -> Color(0xFF103242)
            else -> Color(0xFF0F2E22)
        },
        label = "ptt_bg"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("intercom_walkie_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131C21)),
        border = BorderStroke(1.2.dp, borderAccent)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header: Room Name (tap to edit) + Auto-Hear Speaker Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showRenameDialog = true }
                        .padding(vertical = 2.dp)
                        .testTag("intercom_room_name_btn")
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(WhatsAppGreen.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.RecordVoiceOver,
                            contentDescription = "Walkie-Talkie Intercom",
                            tint = WhatsAppGreen,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = "Walkie-Talkie • ${intercom.roomLabel}",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (intercom.roomPasscode.isNotBlank()) {
                                Icon(Icons.Default.Lock, contentDescription = "Passcode Locked", tint = WhatsAppGreen, modifier = Modifier.size(13.dp))
                            }
                            if (intercom.isHeadsetConnected) {
                                Icon(Icons.Default.Headphones, contentDescription = "Headset Connected", tint = Color(0xFF38BDF8), modifier = Modifier.size(13.dp))
                            }
                            Icon(Icons.Default.Edit, contentDescription = "Rename Device", tint = WhatsAppSubtleText, modifier = Modifier.size(13.dp))
                        }
                        Text(
                            text = if (intercom.peers.isEmpty()) "Local Wi-Fi LAN & Hotspot • Zero cloud"
                            else "${intercom.peers.size} device${if (intercom.peers.size == 1) "" else "s"} ready on local Wi-Fi",
                            color = WhatsAppSubtleText,
                            fontSize = 11.5.sp,
                            maxLines = 1
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Switch(
                        checked = intercom.isAutoHearEnabled,
                        onCheckedChange = { IntercomEngine.setAutoHearEnabled(context, it) },
                        modifier = Modifier.testTag("intercom_auto_hear_switch")
                    )
                    Text(
                        text = if (intercom.isAutoHearEnabled) "Auto-Hear" else "Muted",
                        color = if (intercom.isAutoHearEnabled) WhatsAppGreen else WhatsAppSubtleText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Target Room Selector Row (All Rooms + Auto-Discovered Floors/Rooms)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val allSelected = intercom.selectedTargetId == null
                Surface(
                    onClick = { IntercomEngine.selectTarget(null) },
                    shape = RoundedCornerShape(999.dp),
                    color = if (allSelected) WhatsAppGreen.copy(alpha = 0.22f) else Color(0xFF0B141B),
                    border = BorderStroke(1.dp, if (allSelected) WhatsAppGreen else Color(0xFF26353E)),
                    modifier = Modifier.testTag("intercom_target_all")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Default.Campaign, contentDescription = null, tint = if (allSelected) WhatsAppGreen else WhatsAppSubtleText, modifier = Modifier.size(15.dp))
                        Text(
                            "All Rooms",
                            color = if (allSelected) Color.White else WhatsAppSubtleText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                intercom.peers.forEach { peer ->
                    val selected = intercom.selectedTargetId == peer.id
                    Surface(
                        onClick = { IntercomEngine.selectTarget(peer.id) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) Color(0xFF38BDF8).copy(alpha = 0.22f) else Color(0xFF0B141B),
                        border = BorderStroke(1.dp, if (selected) Color(0xFF38BDF8) else Color(0xFF26353E)),
                        modifier = Modifier.testTag("intercom_target_${peer.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(WhatsAppGreen))
                            Text(
                                text = peer.roomLabel,
                                color = if (selected) Color.White else Color(0xFFD1D7DB),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // If a specific discovered room is selected, offer instant 1-Tap Video & Voice Ring!
            val selectedPeer = intercom.peers.firstOrNull { it.id == intercom.selectedTargetId }
            if (selectedPeer != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onRingPeer(selectedPeer, false) },
                        border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .testTag("intercom_ring_voice_btn")
                    ) {
                        Icon(Icons.Default.Call, contentDescription = "Ring Voice", tint = WhatsAppGreen, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ring Voice", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { onRingPeer(selectedPeer, true) },
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.Black),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .testTag("intercom_ring_video_btn")
                    ) {
                        Icon(Icons.Default.Videocam, contentDescription = "Ring Video", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ring Video", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            // Big Ergonomic Hold-to-Talk Button (0.2s Instant Radio Transmission)
            val targetLabel = selectedPeer?.roomLabel ?: "All Rooms"
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(pttBg)
                    .pointerInput(context) {
                        detectTapGestures(
                            onPress = {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!hasMic) {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    return@detectTapGestures
                                }
                                IntercomEngine.startTalking(context)
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    IntercomEngine.stopTalking()
                                }
                            }
                        )
                    }
                    .testTag("intercom_hold_to_talk_btn"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = when {
                            intercom.isTalking -> Icons.Default.GraphicEq
                            isReceiving -> Icons.Default.VolumeUp
                            else -> Icons.Default.Mic
                        },
                        contentDescription = "Hold to Talk",
                        tint = if (intercom.isTalking) Color.Black else if (isReceiving) Color(0xFF38BDF8) else WhatsAppGreen,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = when {
                                intercom.isTalking -> "TALKING TO ${targetLabel.uppercase()}..."
                                isReceiving -> "HEARING: ${intercom.activeIncomingRoom}"
                                else -> "HOLD TO TALK • $targetLabel"
                            },
                            color = if (intercom.isTalking) Color.Black else Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.sp,
                            maxLines = 1
                        )
                        Text(
                            text = if (intercom.isTalking) "Release to listen" else intercom.lastActivityNote,
                            color = if (intercom.isTalking) Color.Black.copy(alpha = 0.72f) else WhatsAppSubtleText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Locked-Screen Always-Ready Background Intercom Status Strip
            Surface(
                onClick = { IntercomEngine.setBackgroundAlwaysReady(context, !intercom.isBackgroundAlwaysReady) },
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFF0B141B),
                border = BorderStroke(
                    1.dp,
                    if (intercom.isBackgroundAlwaysReady) WhatsAppGreen.copy(alpha = 0.35f) else Color(0xFF26353E)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("intercom_bg_always_ready_chip")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (intercom.isBackgroundAlwaysReady) Icons.Default.NotificationsActive else Icons.Default.NotificationsPaused,
                            contentDescription = null,
                            tint = if (intercom.isBackgroundAlwaysReady) WhatsAppGreen else WhatsAppSubtleText,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (intercom.isBackgroundAlwaysReady) "Locked-Screen Intercom ON (Always Ready)"
                            else "Locked-Screen Intercom OFF",
                            color = if (intercom.isBackgroundAlwaysReady) Color(0xFFD1FAE5) else WhatsAppSubtleText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (intercom.isBackgroundAlwaysReady) "Active" else "Tap",
                        color = if (intercom.isBackgroundAlwaysReady) WhatsAppGreen else WhatsAppSubtleText,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = Color(0xFF131C21),
            title = { Text("Name This Room / Floor", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Give this phone a clear room name so family, guests, or staff know which floor is calling.",
                        color = WhatsAppSubtleText,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = roomDraft,
                        onValueChange = { roomDraft = it.take(28) },
                        label = { Text("Room / Floor Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Ground Floor", "Floor 2", "Floor 3", "Kitchen", "Reception", "Room 101").forEach { preset ->
                            SuggestionChip(
                                onClick = { roomDraft = preset },
                                label = { Text(preset, fontSize = 11.5.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        IntercomEngine.setRoomLabel(context, roomDraft)
                        showRenameDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.Black)
                ) {
                    Text("Save Name", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel", color = WhatsAppSubtleText)
                }
            }
        )
    }
}
