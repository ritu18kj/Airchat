package com.aetherweb.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aetherweb.app.FamilyHubManager
import com.aetherweb.app.IntercomEngine

private data class SetupScenarioOption(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val presets: List<String>
)

private val SETUP_SCENARIOS = listOf(
    SetupScenarioOption(
        id = "home",
        title = "Home / Multi-Floor",
        subtitle = "3-floor intercom + free family HD video on home Wi-Fi",
        icon = Icons.Default.Home,
        presets = listOf("Ground Floor", "Floor 2", "Floor 3", "Kitchen", "Living Room")
    ),
    SetupScenarioOption(
        id = "hotel",
        title = "Hotel / Shop / Office",
        subtitle = "Room-to-reception calling & browser guest video",
        icon = Icons.Default.Apartment,
        presets = listOf("Reception", "Room 101", "Room 102", "Counter", "Back Office")
    ),
    SetupScenarioOption(
        id = "travel",
        title = "Travel / No-Signal",
        subtitle = "Offline hotspot chat, BLE mesh & 1-bar Visual Assist",
        icon = Icons.Default.Explore,
        presets = listOf("Lead Phone", "Car 1", "Camp Base", "Scout")
    )
)

/**
 * 15-Second First-Launch Family & Building Setup Sheet.
 * Configures room/floor identity, Always-On Background Intercom, and One-SIM Family Hub role in 2 quick taps.
 */
@Composable
fun FamilySetupOnboardingSheet(
    initialRoomLabel: String,
    initialScenario: String,
    initialHubEnabled: Boolean,
    onCompleted: (scenario: String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedScenario by remember { mutableStateOf(initialScenario.ifBlank { "home" }) }
    val activeScenarioObj = SETUP_SCENARIOS.firstOrNull { it.id == selectedScenario } ?: SETUP_SCENARIOS.first()
    var roomName by remember { mutableStateOf(initialRoomLabel.ifBlank { activeScenarioObj.presets.first() }) }
    var enableFamilySimHub by remember { mutableStateOf(initialHubEnabled) }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("family_setup_onboarding_sheet"),
        color = Color(0xFF0B141A)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quick 15-Second Setup",
                        color = WhatsAppGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Where will you use AirChat?",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 22.sp
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("onboarding_skip_btn")
                ) {
                    Text("Skip", color = WhatsAppSubtleText)
                }
            }

            // 1. Choose Environment
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SETUP_SCENARIOS.forEach { option ->
                    val selected = selectedScenario == option.id
                    Surface(
                        onClick = {
                            selectedScenario = option.id
                            if (roomName.isBlank() || SETUP_SCENARIOS.any { s -> s.presets.contains(roomName) }) {
                                roomName = option.presets.first()
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) WhatsAppGreen.copy(alpha = 0.14f) else Color(0xFF131C21),
                        border = BorderStroke(1.2.dp, if (selected) WhatsAppGreen else Color(0xFF23323B)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("onboarding_scenario_${option.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) WhatsAppGreen else Color(0xFF1F2C34)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    option.icon,
                                    contentDescription = null,
                                    tint = if (selected) Color.Black else WhatsAppGreen,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(option.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(option.subtitle, color = WhatsAppSubtleText, fontSize = 12.sp)
                            }
                            if (selected) {
                                Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = WhatsAppGreen)
                            }
                        }
                    }
                }
            }

            // 2. Name This Floor / Room
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF131C21),
                border = BorderStroke(1.dp, Color(0xFF23323B)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Name this phone / room",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    OutlinedTextField(
                        value = roomName,
                        onValueChange = { roomName = it.take(28) },
                        label = { Text("Room or Floor Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("onboarding_room_input")
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        activeScenarioObj.presets.forEach { preset ->
                            FilterChip(
                                selected = roomName == preset,
                                onClick = { roomName = preset },
                                label = { Text(preset, fontSize = 12.sp) }
                            )
                        }
                    }
                }
            }

            // 3. One-SIM Family Hub Role
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF10222A),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.SimCard, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(26.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Make this phone the 1-SIM Family Hub",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Safely lets ₹0-SIM family phones on your Wi-Fi send long-distance alerts & 10k Visual Assist under a strict Data Guard cap (0 KB YouTube/update drain).",
                            color = WhatsAppSubtleText,
                            fontSize = 11.5.sp
                        )
                    }
                    Switch(
                        checked = enableFamilySimHub,
                        onCheckedChange = { enableFamilySimHub = it },
                        modifier = Modifier.testTag("onboarding_hub_switch")
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = {
                    val finalRoom = roomName.trim().ifBlank { activeScenarioObj.presets.first() }
                    FamilyHubManager.completeOnboarding(
                        context = context,
                        scenario = selectedScenario,
                        roomLabel = finalRoom,
                        enableHub = enableFamilySimHub
                    )
                    IntercomEngine.start(context)
                    onCompleted(selectedScenario)
                },
                colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.Black),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("onboarding_start_btn")
            ) {
                Icon(Icons.Default.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Start Intercom & Video Ready", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            }
        }
    }
}
