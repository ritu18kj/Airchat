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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aetherweb.app.BleMeshManager
import com.aetherweb.app.CellularBridgeClient
import com.aetherweb.app.MeshState
import com.aetherweb.app.MeshStorageManager
import com.aetherweb.app.MeshViewModel
import com.aetherweb.app.ui.components.WhatsAppGreen
import com.aetherweb.app.ui.components.WhatsAppSubtleText

/**
 * Minimal Signal/Bitchat-style Settings sheet:
 * 5 Essential Blocks (Profile, Power Mode 3-way pill, Internet Bridge, Privacy & Lock, SOS)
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

    val dataGuard by CellularBridgeClient.guardState.collectAsStateWithLifecycle()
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
                                Text("Standby Radio Mode", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (uiState.isAppSleeping) "All mesh radios OFF" else uiState.bleDutyCycleLabel,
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

                // 1B. Zero-Drain Cellular Bridge & Host Data Guard
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, if (dataGuard.isPausedByBudget) Color(0xFFFF5252).copy(alpha = 0.55f) else dividerColor)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (dataGuard.isBridgeEnabled && !dataGuard.isPausedByBudget) WhatsAppGreen else Color(0xFFFFAB40),
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text("Zero-Drain Host Data Guard", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = "${dataGuard.usedKb} KB shared / ${dataGuard.budgetCapMb} MB cap • 0 KB OS drain",
                                        color = WhatsAppSubtleText,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Switch(
                                checked = dataGuard.isBridgeEnabled,
                                onCheckedChange = { CellularBridgeClient.setBridgeEnabled(it) },
                                modifier = Modifier.testTag("host_data_guard_switch")
                            )
                        }

                        LinearProgressIndicator(
                            progress = { dataGuard.usageFraction },
                            color = if (dataGuard.isPausedByBudget) Color(0xFFFF5252) else WhatsAppGreen,
                            trackColor = Color(0xFF1F2C34),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(5, 15, 50).forEach { capMb ->
                                val selected = dataGuard.budgetCapMb == capMb
                                Surface(
                                    onClick = { CellularBridgeClient.setBudgetCapMb(capMb) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) WhatsAppGreen.copy(alpha = 0.2f) else Color(0xFF0B141B),
                                    border = BorderStroke(1.dp, if (selected) WhatsAppGreen else dividerColor),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 36.dp)
                                        .testTag("data_guard_cap_${capMb}mb")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "$capMb MB",
                                            color = if (selected) WhatsAppGreen else Color(0xFFD1D7DB),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                            TextButton(
                                onClick = { CellularBridgeClient.resetSessionCounters() },
                                modifier = Modifier.testTag("data_guard_reset_btn")
                            ) {
                                Text("Reset", color = skyBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // 2. Internet Bridge (Switch + inline PIN badge, expands PIN editor only when ON)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, dividerColor)
                ) {
                    Column {
                        CompactSwitchRow(
                            icon = Icons.Default.Public,
                            iconTint = if (uiState.isCloudBridgeEnabled) skyBlue else WhatsAppSubtleText,
                            label = "Internet Bridge",
                            badge = if (uiState.isCloudBridgeEnabled) uiState.webSessionPin else null,
                            checked = uiState.isCloudBridgeEnabled,
                            onCheckedChange = { enabled ->
                                viewModel.toggleCloudBridge(enabled = enabled, customPin = pinInput)
                            },
                            testTag = "cloud_bridge_switch"
                        )
                        AnimatedVisibility(visible = uiState.isCloudBridgeEnabled) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 48.dp, end = 14.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = pinInput,
                                    onValueChange = { pinInput = it.filter { ch -> ch.isLetterOrDigit() }.take(10) },
                                    singleLine = true,
                                    placeholder = { Text("PIN") },
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = {
                                    val pin = pinInput.trim().ifBlank { "482910" }
                                    viewModel.toggleCloudBridge(enabled = true, customPin = pin)
                                    Toast.makeText(context, "PIN $pin", Toast.LENGTH_SHORT).show()
                                }) {
                                    Text("Set", color = skyBlue, fontWeight = FontWeight.Bold)
                                }
                                TextButton(onClick = {
                                    val pin = pinInput.trim().ifBlank { "482910" }
                                    viewModel.verifyCloudBridgeRoundTrip(pin)
                                    Toast.makeText(context, "Testing...", Toast.LENGTH_SHORT).show()
                                }) {
                                    Text("Test", color = WhatsAppGreen, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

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

                // 5. Advanced ▸ (Collapsed by default)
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
