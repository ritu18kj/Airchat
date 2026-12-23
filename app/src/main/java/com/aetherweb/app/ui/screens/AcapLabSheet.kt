package com.aetherweb.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aetherweb.app.HotspotBandPolicy
import com.aetherweb.app.MeshNetworkManager
import com.aetherweb.app.R
import com.aetherweb.app.WifiAwareState
import com.aetherweb.app.acap.*
import java.util.Locale

/**
 * Full ACAP v1 Adaptive Network Lab bottom sheet:
 *  1. Active Graceful Degradation Mode (Video -> Voice -> PTT -> Micro-Text -> DTN)
 *  2. Live wire-byte compression & DTN bundle queue telemetry
 *  3. Real in-process Multi-Hop Benchmark (ACAP v1 FEC+NACK vs Naive JSON Flood)
 *  4. Live Chaos Fault Injector (packet loss, blackout, added jitter, hop cap)
 *  5. Live Neighbor Link Table (EWMA ETX, RSSI, RTT, battery-aware relay score)
 *  6. One-tap CSV export for research plots & field experiments
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AcapLabSheet(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val mode by AcapEngine.modeController.currentMode.collectAsStateWithLifecycle()
    val chaos by AcapEngine.chaosInjector.config.collectAsStateWithLifecycle()
    val summary by AcapEngine.telemetry.summary.collectAsStateWithLifecycle()
    val neighbors by AcapEngine.linkTable.snapshot.collectAsStateWithLifecycle()
    val dtnCount by AcapEngine.dtnPendingCount.collectAsStateWithLifecycle()
    val benchmark by AcapEngine.lastBenchmark.collectAsStateWithLifecycle()
    val isRunning by AcapEngine.isBenchmarkRunning.collectAsStateWithLifecycle()
    val sleepOffloadEnabled by AcapEngine.sleepOffloadEnabled.collectAsStateWithLifecycle()
    val wakeEvents by AcapEngine.wakeEventsCount.collectAsStateWithLifecycle()
    val extAdvTx by AcapEngine.extAdvTxCount.collectAsStateWithLifecycle()
    val extAdvRx by AcapEngine.extAdvRxCount.collectAsStateWithLifecycle()
    val trickleSuppressed by AcapEngine.trickleSuppressedCount.collectAsStateWithLifecycle()
    val codedPhySupported by AcapEngine.codedPhySupported.collectAsStateWithLifecycle()
    val hwCaps by AcapEngine.hwCapabilities.collectAsStateWithLifecycle()
    val autoModeEnabled by AcapEngine.autoModeEnabled.collectAsStateWithLifecycle()
    val voiceAutoPlay by VoiceBurstPlayer.autoPlayEnabled.collectAsStateWithLifecycle()
    val voiceRxCount by VoiceBurstPlayer.rxBurstsCount.collectAsStateWithLifecycle()
    val voiceFecHealed by VoiceBurstPlayer.fecHealedBurstsCount.collectAsStateWithLifecycle()
    val voiceLastSummary by VoiceBurstPlayer.lastBurstSummary.collectAsStateWithLifecycle()
    val aeadEnabled by AcapEngine.aeadEncryptionEnabled.collectAsStateWithLifecycle()
    val nanManager = remember { AcapEngine.wifiAwareNanManager }
    val nanState by (nanManager?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(WifiAwareState()) }).collectAsStateWithLifecycle()
    val hotspotManager = remember { MeshNetworkManager.hotspotManager }
    val hotspotInfo by (hotspotManager?.hotspotState ?: remember { kotlinx.coroutines.flow.MutableStateFlow(com.aetherweb.app.HotspotInfo()) }).collectAsStateWithLifecycle()
    val activeVoiceCodec = remember { VoiceBurstFramer.activeBackend.codecLabel }
    var privacyPinInput by remember { mutableStateOf("") }
    var showHybridSheet by remember { mutableStateOf(false) }
    var showDeveloperLab by remember { mutableStateOf(false) }

    var benchHops by remember { mutableIntStateOf(3) }
    var benchLossPct by remember { mutableIntStateOf(35) }

    // Interactive Auto-Router Simulator state
    var simIntent by remember { mutableStateOf(AcapDemandIntent.LIVE_VIDEO) }
    var simRssi by remember { mutableIntStateOf(-68) }
    var simBattery by remember { mutableIntStateOf(72) }
    var simPeers by remember { mutableIntStateOf(3) }
    var simPeerHasApk by remember { mutableStateOf(true) }
    var simLossPct by remember { mutableIntStateOf(8) }
    val simDecision = remember(simIntent, simRssi, simBattery, simPeers, simPeerHasApk, simLossPct, hwCaps) {
        AcapAutoRouter.decide(
            demand = AcapDemand(
                intent = simIntent,
                payloadBytes = if (simIntent == AcapDemandIntent.BULK_FILE) 48L * 1024L * 1024L else 128L,
                peerHasApk = simPeerHasApk
            ),
            env = AcapEnvContext(
                codedPhyHw = hwCaps.codedPhy || codedPhySupported,
                wifiAwareHw = hwCaps.wifiAwareNan,
                dualStaApHw = hwCaps.dualStaApConcurrency,
                leAudioBroadcastHw = hwCaps.leAudioBroadcast,
                rssiDbm = simRssi,
                lossPercent = simLossPct,
                batteryPercent = simBattery,
                peerCount = simPeers,
                hasActiveWifiLink = simRssi > -80 && simPeers > 0 && simLossPct < 40
            )
        )
    }
    val simRelayBurst = remember(dtnCount, simRssi, simBattery, simIntent) {
        AcapAutoRouter.shouldUpgradeBleEncounterToWifiBurst(
            missingDtnBytes = maxOf(dtnCount, 12) * 512L,
            peerRssiDbm = simRssi,
            batteryPercent = simBattery,
            isEmergency = simIntent == AcapDemandIntent.SOS
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.testTag("acap_lab_sheet")
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.acap_lab_title),
                            color = MaterialTheme.colorScheme.onBackground,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        Text(
                            text = mode.detail,
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("acap_lab_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Lab",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Clean Consumer Status Summary
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AcapKpiTile(
                        label = "Connection",
                        value = if (autoModeEnabled) "Auto" else "Manual",
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    AcapKpiTile(
                        label = "Waiting",
                        value = "$dtnCount",
                        accent = if (dtnCount > 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    AcapKpiTile(
                        label = "Nearby",
                        value = "${neighbors.size}",
                        accent = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Phases E, F & G Launcher Card: Any-Network Swarm, Zero-QR & Crowd-Beacon
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("acap_open_hybrid_swarm_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.hybrid_swarm_title),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = stringResource(R.string.hybrid_swarm_subtitle),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.5.sp
                            )
                        }
                        Button(
                            onClick = { showHybridSheet = true },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("acap_open_hybrid_swarm_button")
                        ) {
                            Text(stringResource(R.string.hybrid_open_swarm), fontSize = 12.sp)
                        }
                    }
                }
            }

            // Radio & Power Plane Card (Sleep Offload, Coded PHY, Trickle, Privacy, Voice Codec)
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("acap_radio_plane_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.BatterySaver,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.acap_radio_plane_title),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = stringResource(R.string.acap_sleep_offload_label),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = stringResource(R.string.acap_sleep_offload_subtitle),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp
                                )
                            }
                            Switch(
                                checked = sleepOffloadEnabled,
                                onCheckedChange = { enabled ->
                                    AcapEngine.setSleepOffloadEnabled(enabled)
                                    val ble = MeshNetworkManager.bleMeshManager
                                    if (enabled) ble?.startHardwareOffloadSleepScan()
                                    else ble?.stopHardwareOffloadSleepScan()
                                },
                                modifier = Modifier.testTag("acap_sleep_offload_toggle")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Smart Auto Mode",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = "Automatically chooses the best range and speed for each message",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp
                                )
                            }
                            Switch(
                                checked = autoModeEnabled,
                                onCheckedChange = { AcapEngine.setAutoModeEnabled(it) },
                                modifier = Modifier.testTag("acap_auto_mode_toggle")
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = stringResource(R.string.acap_voice_autoplay_label),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = "Play short offline voice notes as soon as they arrive",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Switch(
                                checked = voiceAutoPlay,
                                onCheckedChange = { VoiceBurstPlayer.setAutoPlayEnabled(it) },
                                modifier = Modifier.testTag("acap_voice_autoplay_toggle")
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        Text(
                            text = "Hotspot Range vs Speed",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                HotspotBandPolicy.AUTO_BY_DEMAND to "Auto",
                                HotspotBandPolicy.PREFER_2_4GHZ_RANGE to "Long Range",
                                HotspotBandPolicy.PREFER_5GHZ_SPEED to "Fast Speed"
                            ).forEach { (policy, short) ->
                                FilterChip(
                                    selected = hotspotInfo.bandPolicy == policy,
                                    onClick = { hotspotManager?.setBandPolicy(policy) },
                                    label = { Text(short, fontSize = 11.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f).testTag("acap_band_${short.lowercase().replace(" ", "_")}")
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = privacyPinInput,
                                onValueChange = { privacyPinInput = it.take(16) },
                                label = { Text("Private Room PIN (optional)", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("acap_aead_pin_input")
                            )
                            Button(
                                onClick = {
                                    AcapEngine.setRoomPrivacyPin(privacyPinInput)
                                    val msg = if (privacyPinInput.isBlank()) "Room lock cleared" else "Room locked with your PIN"
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("acap_aead_apply_btn")
                            ) {
                                Text(if (aeadEnabled) "Locked" else "Lock", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Single Collapsed Toggle for ALL Developer, Protocol & Research Lab Controls
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showDeveloperLab = !showDeveloperLab }
                            .padding(horizontal = 14.dp, vertical = 14.dp)
                            .testTag("acap_developer_lab_toggle"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Science,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Developer & Research Lab",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.5.sp
                            )
                            Text(
                                text = if (showDeveloperLab) "Tap to hide technical tools" else "Protocol stats, simulator, stress tests & logs",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                        Icon(
                            imageVector = if (showDeveloperLab) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (showDeveloperLab) "Hide Developer Lab" else "Show Developer Lab",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (showDeveloperLab) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Radio Telemetry & Codec Stats",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AcapMiniStat("Coded PHY S=8", if (codedPhySupported) "Ready" else "1M Fallback", Modifier.weight(1f))
                                AcapMiniStat("ExtAdv TX/RX", "$extAdvTx / $extAdvRx", Modifier.weight(1f))
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AcapMiniStat("Trickle Suppressed", "$trickleSuppressed", Modifier.weight(1f))
                                AcapMiniStat("HW Wakeups", "$wakeEvents", Modifier.weight(1f))
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AcapMiniStat("Wire Saved", "${String.format(Locale.US, "%.1f", summary.avgCompressionFactor)}x", Modifier.weight(1f))
                                AcapMiniStat("Active Mode", mode.shortLabel, Modifier.weight(1f))
                            }
                            Text(
                                text = "Voice RX: $voiceRxCount • FEC healed: $voiceFecHealed • $voiceLastSummary",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp
                            )
                            Text(
                                text = "$activeVoiceCodec • Wi-Fi Aware: ${if (hwCaps.wifiAwareNan) "Yes" else "No"} • Dual STA+AP: ${if (hwCaps.dualStaApConcurrency) "Yes" else "No"} • Auracast: ${if (hwCaps.leAudioBroadcast) "Yes" else "No"}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp
                            )
                        }
                    }
                }
            }

            if (showDeveloperLab) {
            // ACAP Multi-Modal Auto-Router ("AI Auto Mode") Card
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("acap_auto_router_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = stringResource(R.string.acap_auto_router_title),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.5.sp
                                    )
                                    Text(
                                        text = stringResource(R.string.acap_auto_router_subtitle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                        fontSize = 10.5.sp,
                                        lineHeight = 13.5.sp
                                    )
                                }
                            }
                            Switch(
                                checked = autoModeEnabled,
                                onCheckedChange = { AcapEngine.setAutoModeEnabled(it) },
                                modifier = Modifier.testTag("acap_auto_mode_toggle")
                            )
                        }

                        // Demand intent chips (wraps cleanly in 2 rows)
                        val primaryIntents = listOf(
                            AcapDemandIntent.SOS,
                            AcapDemandIntent.MICRO_TEXT,
                            AcapDemandIntent.PTT_VOICE,
                            AcapDemandIntent.LIVE_VIDEO,
                            AcapDemandIntent.BULK_FILE,
                            AcapDemandIntent.WEB_GUEST
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            primaryIntents.take(3).forEach { intent ->
                                FilterChip(
                                    selected = simIntent == intent,
                                    onClick = { simIntent = intent },
                                    label = { Text(intent.label.substringBefore(" "), fontSize = 11.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f).testTag("acap_intent_${intent.name.lowercase()}")
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            primaryIntents.drop(3).forEach { intent ->
                                FilterChip(
                                    selected = simIntent == intent,
                                    onClick = { simIntent = intent },
                                    label = { Text(intent.label.substringBefore(" "), fontSize = 11.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f).testTag("acap_intent_${intent.name.lowercase()}")
                                )
                            }
                        }

                        // Live link sliders
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("RSSI: $simRssi dBm", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text("Loss: $simLossPct%", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text("Bat: $simBattery%", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                            Slider(
                                value = simRssi.toFloat(),
                                onValueChange = { simRssi = it.toInt() },
                                valueRange = -102f..-40f,
                                modifier = Modifier.testTag("acap_sim_rssi_slider")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilterChip(
                                    selected = simPeerHasApk,
                                    onClick = { simPeerHasApk = !simPeerHasApk },
                                    label = { Text(if (simPeerHasApk) "Peer has APK" else "No APK (Web)", fontSize = 11.sp) },
                                    modifier = Modifier.testTag("acap_sim_apk_chip")
                                )
                                FilterChip(
                                    selected = simPeers >= 12,
                                    onClick = { simPeers = if (simPeers >= 12) 3 else 18 },
                                    label = { Text(if (simPeers >= 12) "Crowd (18)" else "Normal (3)", fontSize = 11.sp) },
                                    modifier = Modifier.testTag("acap_sim_crowd_chip")
                                )
                                FilterChip(
                                    selected = simLossPct >= 40,
                                    onClick = { simLossPct = if (simLossPct >= 40) 8 else 50 },
                                    label = { Text(if (simLossPct >= 40) "Loss 50%" else "Loss 8%", fontSize = 11.sp) },
                                    modifier = Modifier.testTag("acap_sim_loss_chip")
                                )
                            }
                        }

                        // Explainable Decision Output
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth().testTag("acap_auto_decision_box")
                        ) {
                            Column(
                                modifier = Modifier.padding(11.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = simDecision.shortBadge,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp
                                    )
                                    Text(
                                        text = "${simDecision.confidencePercent}% conf",
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp
                                    )
                                }
                                Text(
                                    text = "${simDecision.radio.label} • ${simDecision.codec.label}",
                                    color = MaterialTheme.colorScheme.onBackground,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp
                                )
                                Text(
                                    text = "Power: ${simDecision.power.label} • Range: ${simDecision.radio.rangeHint} • Speed: ${simDecision.radio.throughputHint}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                    fontSize = 10.sp
                                )
                                Text(
                                    text = simDecision.reason,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    lineHeight = 14.5.sp
                                )
                                Text(
                                    text = "Relay-Burst: ${if (simRelayBurst.shouldUpgradeToWifi) "UPGRADE → ${simRelayBurst.recommendedBand}" else "STAY BLE"} (${simRelayBurst.reason})",
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.5.sp,
                                    lineHeight = 12.5.sp
                                )
                            }
                        }
                    }
                }
            }

            // Phase C & D: Wi-Fi Aware NAN, 5GHz/2.4GHz Band Policy, Easy Connect DPP & AEAD Privacy
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("acap_phase_cd_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.acap_phase_cd_title),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp
                            )
                        }

                        // Wi-Fi Aware NAN control row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = stringResource(R.string.acap_nan_toggle_label),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = "${nanState.status} • Peers: ${nanState.discoveredPeers.size}" +
                                        (nanState.activeDataPathIpv6?.let { " • NDP: $it" } ?: ""),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                    fontSize = 10.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = nanState.isAttached || nanState.isPublishing,
                                enabled = nanManager != null && nanState.hardwareSupported,
                                onCheckedChange = { enable ->
                                    if (enable) nanManager?.start(MeshNetworkManager.uiState.value.localUserName.ifBlank { "AirChat Node" })
                                    else nanManager?.stop()
                                },
                                modifier = Modifier.testTag("acap_nan_toggle")
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

                        // Wi-Fi Direct / Hotspot Band Policy chips
                        Text(
                            text = "Band Policy (Live: ${hotspotInfo.operatingBand}) • Easy Connect DPP: ${if (hotspotInfo.easyConnectSupported) "Ready" else "Standard QR"}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                HotspotBandPolicy.AUTO_BY_DEMAND to "Auto",
                                HotspotBandPolicy.PREFER_2_4GHZ_RANGE to "2.4 GHz",
                                HotspotBandPolicy.PREFER_5GHZ_SPEED to "5 GHz"
                            ).forEach { (policy, short) ->
                                FilterChip(
                                    selected = hotspotInfo.bandPolicy == policy,
                                    onClick = { hotspotManager?.setBandPolicy(policy) },
                                    label = { Text(short, fontSize = 11.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f).testTag("acap_band_${short.lowercase().replace(" ", "_")}")
                                )
                            }
                        }

                        // AEAD Compress -> Pad -> AES-256-GCM Room Seal
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = privacyPinInput,
                                onValueChange = { privacyPinInput = it.take(16) },
                                label = { Text("Room AEAD PIN (optional)", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("acap_aead_pin_input")
                            )
                            Button(
                                onClick = {
                                    AcapEngine.setRoomPrivacyPin(privacyPinInput)
                                    val msg = if (privacyPinInput.isBlank()) "AEAD cleared (padded binary only)" else "AES-256-GCM sealed after pad"
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("acap_aead_apply_btn")
                            ) {
                                Text(if (aeadEnabled) "Sealed" else "Seal", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(
                            text = "Wire Privacy: Compress → Random-Pad (64/128/192B)${if (aeadEnabled) " → AES-256-GCM" else ""} • Offline PWA: /manifest.webmanifest + /sw.js",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                            lineHeight = 12.5.sp
                        )
                    }
                }
            }

            // Multi-Hop Stress Benchmark Card
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("acap_benchmark_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Multi-Hop Stress Benchmark",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp
                            )
                        }
                        Text(
                            text = "Runs real ACAP v1 binary encoding, CRC-16, XOR parity FEC & selective NACK vs naive JSON chunk flooding across $benchHops hops at $benchLossPct% loss/hop.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Hops: $benchHops", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("Per-hop loss: $benchLossPct%", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Slider(
                                value = benchLossPct.toFloat(),
                                onValueChange = { benchLossPct = it.toInt() },
                                valueRange = 10f..60f,
                                modifier = Modifier.testTag("acap_bench_loss_slider")
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(2, 3, 4).forEach { h ->
                                    FilterChip(
                                        selected = benchHops == h,
                                        onClick = { benchHops = h },
                                        label = { Text("$h hops", fontSize = 12.sp) },
                                        modifier = Modifier.testTag("acap_bench_hop_$h")
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = { AcapEngine.runStressBenchmark(hops = benchHops, perHopLossPercent = benchLossPct, messagesCount = 60) },
                            enabled = !isRunning,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("acap_run_benchmark_btn")
                        ) {
                            if (isRunning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Running 60-msg Multi-Hop Trial…")
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.acap_run_benchmark), fontWeight = FontWeight.Bold)
                            }
                        }

                        benchmark?.let { result ->
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BenchmarkColumn(
                                    title = "Naive JSON Flood",
                                    stats = result.naiveBaseline,
                                    accent = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                BenchmarkColumn(
                                    title = "ACAP v1 (FEC+NACK)",
                                    stats = result.acapV1,
                                    accent = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Text(
                                text = "Single frame: ${result.singleMsgJsonBytes}B JSON -> ${result.singleMsgAcapBytes}B ACAP (${String.format(Locale.US, "%.2f", result.headerWireReductionX)}x smaller) • FEC healed: ${result.acapV1.fecHealedCount} shards",
                                color = MaterialTheme.colorScheme.primary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            // Chaos Fault Injector Card
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (chaos.enabled) MaterialTheme.colorScheme.error.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("acap_chaos_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(
                                    imageVector = Icons.Default.BugReport,
                                    contentDescription = null,
                                    tint = if (chaos.enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = stringResource(R.string.acap_chaos_title),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.5.sp
                                )
                            }
                            Switch(
                                checked = chaos.enabled,
                                onCheckedChange = { enabled ->
                                    AcapEngine.chaosInjector.update { it.copy(enabled = enabled) }
                                    AcapEngine.refreshAdaptiveMode()
                                },
                                modifier = Modifier.testTag("acap_chaos_toggle")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Simulated loss: ${chaos.packetLossPercent}%", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text("Jitter: +${chaos.addedJitterMs} ms", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Slider(
                            value = chaos.packetLossPercent.toFloat(),
                            onValueChange = { pct ->
                                AcapEngine.chaosInjector.update { it.copy(packetLossPercent = pct.toInt()) }
                                AcapEngine.refreshAdaptiveMode()
                            },
                            enabled = chaos.enabled,
                            valueRange = 0f..90f,
                            modifier = Modifier.testTag("acap_chaos_loss_slider")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Force Blackout (0% link)", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface)
                            Checkbox(
                                checked = chaos.blackoutActive,
                                enabled = chaos.enabled,
                                onCheckedChange = { active ->
                                    AcapEngine.chaosInjector.update { it.copy(blackoutActive = active) }
                                    AcapEngine.refreshAdaptiveMode()
                                },
                                modifier = Modifier.testTag("acap_chaos_blackout_checkbox")
                            )
                        }
                    }
                }
            }

            // Telemetry Summary + CSV Export
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val csv = AcapEngine.telemetry.exportCsv()
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("ACAP Telemetry CSV", csv))
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/csv"
                                putExtra(Intent.EXTRA_SUBJECT, "ACAP v1 Telemetry")
                                putExtra(Intent.EXTRA_TEXT, csv)
                            }
                            try {
                                context.startActivity(Intent.createChooser(shareIntent, "Export ACAP CSV"))
                            } catch (_: Exception) {
                                Toast.makeText(context, "Telemetry CSV copied to clipboard", Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("acap_export_csv_btn")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.acap_export_csv), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            AcapEngine.telemetry.clear()
                            AcapEngine.clearDtnQueue()
                            Toast.makeText(context, "Cleared telemetry & DTN queue", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("acap_clear_lab_btn")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Reset Telemetry", modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Live Neighbor Link Table
            item {
                Text(
                    text = "${stringResource(R.string.acap_neighbors_title)} (${neighbors.size})",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp
                )
            }

            if (neighbors.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Hub,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = stringResource(R.string.acap_no_neighbors),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            } else {
                items(neighbors, key = { it.nodeId }) { link ->
                    val score = link.relayScore(AcapPriority.P3_TEXT_DTN).toInt()
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            score >= 70 -> MaterialTheme.colorScheme.primary
                                            score >= 40 -> MaterialTheme.colorScheme.secondary
                                            else -> MaterialTheme.colorScheme.error
                                        }
                                    )
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${link.displayName} • ${link.radioTier.label}",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "ETX ${String.format(Locale.US, "%.2f", link.etx)} • ${link.rssiDbm} dBm • ${link.ewmaRttMs.toInt()} ms • Bat ${link.batteryPercent}%",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp
                                )
                            }
                            Text(
                                text = "$score",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
            } // end if (showDeveloperLab)
        }
    }
    if (showHybridSheet) {
        HybridSwarmSheet(onDismiss = { showHybridSheet = false })
    }
}

@Composable
private fun AcapKpiTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, color = accent, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f), fontSize = 10.5.sp, maxLines = 1)
        }
    }
}

@Composable
private fun AcapMiniStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                color = MaterialTheme.colorScheme.onBackground,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BenchmarkColumn(
    title: String,
    stats: ProtocolBenchmarkStats,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(title, color = accent, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = "${String.format(Locale.US, "%.1f", stats.deliveryRatePercent)}% delivered",
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            Text(
                text = "${stats.messagesDelivered}/${stats.messagesSent} msgs",
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                fontSize = 11.sp
            )
            Text(
                text = "${stats.totalTransmissions} tx • ${stats.totalWireBytes / 1024} KB",
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp
            )
        }
    }
}
