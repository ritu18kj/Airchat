package com.aetherweb.app.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aetherweb.app.BleMeshManager
import com.aetherweb.app.MeshState
import com.aetherweb.app.MeshStorageManager
import com.aetherweb.app.MeshViewModel
import com.aetherweb.app.QRCodeImage
import com.aetherweb.app.beacon.MuleStatus
import com.aetherweb.app.hybrid.AppHybridRuntime
import com.aetherweb.app.hybrid.RelayConfig
import com.aetherweb.app.hybrid.RelayConfigStore
import com.aetherweb.app.swarm.SwarmTransferEngine
import com.aetherweb.app.ui.components.WhatsAppGreen
import com.aetherweb.app.ui.components.WhatsAppSubtleText

/**
 * Minimal Signal/Bitchat-style Settings sheet:
 * 4 Pure Local-First Blocks (Profile, Power Mode 3-way pill, Privacy & Lock, SOS)
 * + 1 Collapsible "Advanced ▸" drawer for maintenance & power-user controls.
 */
@Composable
fun TransportAndSecuritySheet(
    uiState: MeshState,
    viewModel: MeshViewModel,
    context: Context,
    onDismiss: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenRoomCapacity: () -> Unit,
    onOpenSafetySos: () -> Unit,
    onOpenImportBackup: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    val cardBg = Color(0xFF131C21)
    val dividerColor = Color(0xFF1F2C34)
    val skyBlue = Color(0xFF38BDF8)
    var pinInput by remember(uiState.webSessionPin) {
        mutableStateOf(uiState.webSessionPin.ifBlank { "482910" })
    }
    var showAdvanced by remember { mutableStateOf(false) }
    val savedRelay = remember(context) { RelayConfigStore.load(context) }
    val relayStatus by SwarmTransferEngine.relayClient.status.collectAsStateWithLifecycle()
    var showRelayConfig by remember { mutableStateOf(false) }
    var relayUrl by remember { mutableStateOf(savedRelay.url) }
    var relayRoom by remember { mutableStateOf(savedRelay.roomId.ifBlank { "global-drop" }) }
    var relayPass by remember { mutableStateOf(savedRelay.passphrase) }
    var relayEnabled by remember { mutableStateOf(savedRelay.enabled) }
    var showRelayPass by remember { mutableStateOf(false) }
    var showRelayQr by remember { mutableStateOf(false) }
    val muleCapsules by AppHybridRuntime.muleManager.capsules.collectAsStateWithLifecycle()
    val queuedOfflineCount = remember(muleCapsules) {
        muleCapsules.count { it.status == MuleStatus.CARRIED_LOCALLY }
    }
    val bridgedCount by AppHybridRuntime.bridgedCount.collectAsStateWithLifecycle()

    val isEcoActive = uiState.bleDutyCycleLabel.contains("Standby") || uiState.bleDutyCycleLabel.contains("Saver") || uiState.bleDutyCycleLabel.contains("10%")
    val isSosBoostActive = uiState.bleDutyCycleLabel.contains("SOS") || uiState.bleDutyCycleLabel.contains("92%")
    // 0 = Eco Standby (10%), 1 = Active Mesh, 2 = SOS Boost, 3 = Sleep
    val activePowerMode = when {
        uiState.isAppSleeping -> 3
        isEcoActive -> 0
        isSosBoostActive -> 2
        else -> 1
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            color = Color(0xFF0B141B)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                    Text(
                        "Settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }

                // 0. Profile Card (Tap to edit — no duplicate Announce button)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, dividerColor)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onOpenProfile()
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(WhatsAppGreen.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Person, contentDescription = null, tint = WhatsAppGreen)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(uiState.localUserName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(uiState.localUsernameId, color = WhatsAppGreen, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Edit Profile", tint = WhatsAppSubtleText)
                    }
                }

                // 1. Battery-Safe Radio Mode (Eco 10% · Active · SOS · Sleep)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, dividerColor)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                when (activePowerMode) {
                                    3 -> Icons.Default.Bedtime
                                    0 -> Icons.Default.BatterySaver
                                    2 -> Icons.Default.Sensors
                                    else -> Icons.Default.Bolt
                                },
                                contentDescription = null,
                                tint = when (activePowerMode) {
                                    3 -> Color(0xFF9FA8DA)
                                    0 -> WhatsAppGreen
                                    2 -> Color(0xFFFF5252)
                                    else -> skyBlue
                                },
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Battery Mode", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (uiState.isAppSleeping) "Paused to save battery" else "Balances range and battery life automatically",
                                    color = WhatsAppSubtleText,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF0B141B),
                            border = BorderStroke(1.dp, dividerColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(
                                    Triple(0, "Eco 10%", WhatsAppGreen),
                                    Triple(1, "Active", skyBlue),
                                    Triple(2, "SOS", Color(0xFFFF5252)),
                                    Triple(3, "Sleep", Color(0xFF9FA8DA))
                                ).forEach { (modeIdx, label, accent) ->
                                    val selected = activePowerMode == modeIdx
                                    Surface(
                                        onClick = {
                                            when (modeIdx) {
                                                0 -> {
                                                    if (uiState.isAppSleeping) viewModel.toggleAppSleep()
                                                    viewModel.setBleDutyCycle(BleMeshManager.BleDutyCycle.ECO_STANDBY)
                                                }
                                                1 -> {
                                                    if (uiState.isAppSleeping) viewModel.toggleAppSleep()
                                                    viewModel.setBleDutyCycle(BleMeshManager.BleDutyCycle.BALANCED)
                                                }
                                                2 -> {
                                                    if (uiState.isAppSleeping) viewModel.toggleAppSleep()
                                                    viewModel.setBleDutyCycle(BleMeshManager.BleDutyCycle.HIGH_ACTIVITY)
                                                }
                                                3 -> {
                                                    if (!uiState.isAppSleeping) viewModel.toggleAppSleep()
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (selected) accent else Color.Transparent,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 38.dp)
                                            .testTag("power_mode_$label")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = label,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (selected) Color.Black else Color(0xFFD1D7DB),
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Pure Zero-Cloud Local-First: no Data Guard or Internet Cloud Bridge exposed in Settings.

                // 3. Privacy & Lock (Room PIN · Ghost · Room Limit ▸)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, dividerColor)
                ) {
                    Column {
                        CompactSwitchRow(
                            icon = Icons.Default.Lock,
                            iconTint = if (uiState.isPrivateRoom) WhatsAppGreen else WhatsAppSubtleText,
                            label = "Room PIN",
                            badge = if (uiState.isPrivateRoom) uiState.webSessionPin else null,
                            checked = uiState.isPrivateRoom,
                            onCheckedChange = { viewModel.togglePinGate(it) },
                            testTag = "pin_lock_switch"
                        )
                        HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 48.dp))
                        CompactSwitchRow(
                            icon = Icons.Default.VisibilityOff,
                            iconTint = if (uiState.isGhostMode) Color(0xFFB388FF) else WhatsAppSubtleText,
                            label = "Ghost Mode",
                            checked = uiState.isGhostMode,
                            onCheckedChange = { viewModel.setGhostMode(it) },
                            testTag = "ghost_mode_switch"
                        )
                        HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 48.dp))
                        CompactActionRow(
                            icon = Icons.Default.Group,
                            iconTint = if (uiState.isRoomSealed) Color(0xFFFF5252) else WhatsAppSubtleText,
                            label = "Room Limit",
                            valueText = if (uiState.isRoomSealed) "Sealed" else if (uiState.roomCapacityLimit > 0) "${uiState.roomCapacityLimit} max" else "∞",
                            onClick = {
                                onDismiss()
                                onOpenRoomCapacity()
                            }
                        )
                    }
                }

                // 4. SOS & Panic Wipe (1-line emergency row)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, Color(0xFF3E1F1F))
                ) {
                    CompactActionRow(
                        icon = Icons.Default.Warning,
                        iconTint = Color(0xFFFF5252),
                        label = "SOS & Panic Wipe",
                        labelColor = Color(0xFFFF8A80),
                        valueText = if (uiState.isEmergencyMode) "ACTIVE" else null,
                        onClick = {
                            onDismiss()
                            onOpenSafetySos()
                        }
                    )
                }

                // 5. Online Relay (Cross-City Hybrid Internet Bridge)
                val relayBadgeText = when {
                    relayStatus.connected -> "Connected"
                    relayEnabled -> "Offline"
                    else -> "Not set"
                }
                val relayBadgeColor = when {
                    relayStatus.connected -> WhatsAppGreen
                    relayEnabled -> Color(0xFFF59E0B)
                    else -> WhatsAppSubtleText
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, dividerColor)
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { showRelayConfig = !showRelayConfig }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("online_relay_toggle"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.CloudSync,
                                contentDescription = "Online Relay",
                                tint = relayBadgeColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Online Relay (Cross-City)",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    when {
                                        relayStatus.connected && bridgedCount > 0 ->
                                            "Room: ${relayStatus.roomId} · $bridgedCount bridged"
                                        relayStatus.connected ->
                                            "Room: ${relayStatus.roomId} · ↑${relayStatus.sentFrames} ↓${relayStatus.receivedFrames}"
                                        queuedOfflineCount > 0 ->
                                            "$queuedOfflineCount queued offline (sends when online)"
                                        else -> "Optional encrypted wss:// bridge"
                                    },
                                    color = WhatsAppSubtleText,
                                    fontSize = 11.sp
                                )
                            }
                            Surface(
                                color = relayBadgeColor.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    relayBadgeText,
                                    color = relayBadgeColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                if (showRelayConfig) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = WhatsAppSubtleText,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        AnimatedVisibility(visible = showRelayConfig) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp)
                                    .padding(bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HorizontalDivider(color = dividerColor)
                                OutlinedTextField(
                                    value = relayUrl,
                                    onValueChange = { relayUrl = it },
                                    label = { Text("Relay URL (wss://...)", fontSize = 12.sp) },
                                    placeholder = { Text("wss://your-relay.example.com", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("relay_url_input"),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedBorderColor = WhatsAppGreen,
                                        unfocusedBorderColor = dividerColor,
                                        focusedLabelColor = WhatsAppGreen,
                                        unfocusedLabelColor = WhatsAppSubtleText
                                    )
                                )
                                OutlinedTextField(
                                    value = relayRoom,
                                    onValueChange = { relayRoom = it },
                                    label = { Text("Room ID", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("relay_room_input"),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedBorderColor = WhatsAppGreen,
                                        unfocusedBorderColor = dividerColor,
                                        focusedLabelColor = WhatsAppGreen,
                                        unfocusedLabelColor = WhatsAppSubtleText
                                    )
                                )
                                OutlinedTextField(
                                    value = relayPass,
                                    onValueChange = { relayPass = it },
                                    label = { Text("Passphrase (optional E2EE key)", fontSize = 12.sp) },
                                    singleLine = true,
                                    visualTransformation = if (showRelayPass) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showRelayPass = !showRelayPass }) {
                                            Icon(
                                                if (showRelayPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (showRelayPass) "Hide passphrase" else "Show passphrase",
                                                tint = WhatsAppSubtleText
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("relay_pass_input"),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedBorderColor = WhatsAppGreen,
                                        unfocusedBorderColor = dividerColor,
                                        focusedLabelColor = WhatsAppGreen,
                                        unfocusedLabelColor = WhatsAppSubtleText
                                    )
                                )
                                if (!relayStatus.lastError.isNullOrBlank()) {
                                    Text(
                                        relayStatus.lastError.orEmpty(),
                                        color = Color(0xFFFF8A80),
                                        fontSize = 11.sp
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            val url = relayUrl.trim()
                                            if (url.isBlank()) {
                                                Toast.makeText(context, "Enter a wss:// relay URL", Toast.LENGTH_SHORT).show()
                                            } else {
                                                relayEnabled = true
                                                AppHybridRuntime.connectAndPersistRelay(context, url, relayRoom, relayPass)
                                                Toast.makeText(context, "Connecting to relay…", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = WhatsAppGreen,
                                            contentColor = Color(0xFF04261E)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("relay_connect_button")
                                    ) {
                                        Text("Save & Connect", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            relayEnabled = false
                                            AppHybridRuntime.disconnectAndDisableRelay(context)
                                            Toast.makeText(context, "Relay disconnected", Toast.LENGTH_SHORT).show()
                                        },
                                        border = BorderStroke(1.dp, dividerColor),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("relay_disconnect_button")
                                    ) {
                                        Text("Disconnect", color = WhatsAppSubtleText, fontSize = 13.sp)
                                    }
                                }
                                val shareLink = remember(relayUrl, relayRoom, relayPass) {
                                    RelayConfigStore.encodeRelayLink(
                                        RelayConfig(url = relayUrl, roomId = relayRoom, passphrase = relayPass, enabled = true)
                                    )
                                }
                                if (shareLink != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                                cm.setPrimaryClip(android.content.ClipData.newPlainText("AirChat Relay", shareLink))
                                                Toast.makeText(context, "Relay link copied", Toast.LENGTH_SHORT).show()
                                            },
                                            border = BorderStroke(1.dp, dividerColor),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("relay_copy_link_button")
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = skyBlue, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Copy Link", color = skyBlue, fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { showRelayQr = !showRelayQr },
                                            border = BorderStroke(1.dp, dividerColor),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("relay_qr_button")
                                        ) {
                                            Icon(Icons.Default.QrCode, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (showRelayQr) "Hide QR" else "Share QR", color = WhatsAppGreen, fontSize = 12.sp)
                                        }
                                    }
                                    AnimatedVisibility(visible = showRelayQr) {
                                        Surface(
                                            color = Color.White,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 4.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                QRCodeImage(
                                                    content = shareLink,
                                                    modifier = Modifier.size(180.dp)
                                                )
                                                Spacer(Modifier.height(6.dp))
                                                Text(
                                                    "Scan on another phone to pair instantly",
                                                    color = Color(0xFF0B141B),
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 6. Advanced ▸ (Collapsed by default)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, dividerColor)
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvanced = !showAdvanced }
                                .padding(horizontal = 14.dp, vertical = 13.dp)
                                .testTag("advanced_settings_toggle"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, tint = WhatsAppSubtleText, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(
                                "Advanced",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                if (showAdvanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = WhatsAppSubtleText,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        AnimatedVisibility(visible = showAdvanced) {
                            Column {
                                HorizontalDivider(color = dividerColor)
                                CompactSwitchRow(
                                    icon = Icons.Default.BluetoothAudio,
                                    iconTint = if (uiState.autoShareHotspotOverBle) WhatsAppGreen else WhatsAppSubtleText,
                                    label = "Auto-Beam Password",
                                    checked = uiState.autoShareHotspotOverBle,
                                    onCheckedChange = { viewModel.toggleAutoShareHotspotOverBle(it) },
                                    testTag = "advanced_auto_beam_switch"
                                )
                                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 48.dp))
                                CompactSwitchRow(
                                    icon = Icons.Default.WifiFind,
                                    iconTint = if (uiState.autoJoinBeaconEnabled) WhatsAppGreen else WhatsAppSubtleText,
                                    label = "Auto-Join Beacon",
                                    checked = uiState.autoJoinBeaconEnabled,
                                    onCheckedChange = { viewModel.toggleAutoJoinBeacon(it) },
                                    testTag = "advanced_auto_join_switch"
                                )
                                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 48.dp))
                                CompactSwitchRow(
                                    icon = Icons.Default.Speed,
                                    iconTint = if (uiState.isDataSaverEnabled) WhatsAppGreen else WhatsAppSubtleText,
                                    label = "Low-Data Mode",
                                    checked = uiState.isDataSaverEnabled,
                                    onCheckedChange = { viewModel.toggleDataSaver() },
                                    testTag = "low_data_switch"
                                )
                                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 48.dp))
                                CompactSwitchRow(
                                    icon = Icons.Default.FlashOn,
                                    iconTint = if (uiState.isLiteMode) WhatsAppGreen else WhatsAppSubtleText,
                                    label = "Lite Mode",
                                    checked = uiState.isLiteMode,
                                    onCheckedChange = { viewModel.setLiteMode(it) },
                                    testTag = "lite_mode_switch"
                                )
                                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 48.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.FileDownload, contentDescription = null, tint = WhatsAppSubtleText, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(14.dp))
                                    Text("Backup", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { viewModel.exportChatBackup(context) }) {
                                        Text("Export", color = WhatsAppGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                    TextButton(onClick = {
                                        onDismiss()
                                        onOpenImportBackup()
                                    }) {
                                        Text("Import", color = skyBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 48.dp))
                                CompactActionRow(
                                    icon = Icons.Default.CleaningServices,
                                    iconTint = WhatsAppSubtleText,
                                    label = "Clear Cache",
                                    valueText = MeshStorageManager.formatFileSize(uiState.cacheSizeBytes),
                                    onClick = {
                                        viewModel.runStorageSweep(context)
                                        Toast.makeText(context, "Cache cleared", Toast.LENGTH_SHORT).show()
                                    }
                                )
                                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 48.dp))
                                CompactActionRow(
                                    icon = Icons.Default.BugReport,
                                    iconTint = WhatsAppSubtleText,
                                    label = "Diagnostics",
                                    onClick = {
                                        onDismiss()
                                        onOpenDiagnostics()
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun CompactSwitchRow(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    badge: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (!badge.isNullOrBlank()) {
            Surface(color = Color(0xFF1F2C34), shape = RoundedCornerShape(6.dp)) {
                Text(
                    badge,
                    color = WhatsAppGreen,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun CompactActionRow(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    labelColor: Color = Color.White,
    valueText: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = labelColor, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (!valueText.isNullOrBlank()) {
            Text(valueText, color = WhatsAppSubtleText, fontSize = 12.sp)
            Spacer(Modifier.width(4.dp))
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = WhatsAppSubtleText, modifier = Modifier.size(18.dp))
    }
}
