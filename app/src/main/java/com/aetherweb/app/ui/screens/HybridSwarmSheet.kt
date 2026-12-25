package com.aetherweb.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.provider.OpenableColumns
import android.widget.Toast
import com.aetherweb.app.MeshNetworkManager
import com.aetherweb.app.R
import com.aetherweb.app.beacon.CrowdBeaconRuntime
import com.aetherweb.app.hybrid.AirChatHceService
import com.aetherweb.app.hybrid.AppHybridRuntime
import com.aetherweb.app.hybrid.NetworkFabricManager
import com.aetherweb.app.swarm.SwarmBenchmarkReport
import com.aetherweb.app.swarm.SwarmTransferEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Unified Phases E, F & G sheet:
 * - Zero-QR Connect (Shared Wi-Fi LAN mDNS/UDP, NFC HCE tap-to-join, Dual Drop URL, Open Portal PIN)
 * - AirChat Drop & Swarm Matrix (FastCDC verified chunks, parallel HTTP 206, Fountain UDP, E2EE Hybrid Relay)
 * - Crowd-Drop Beacon, Data-Mule & RF Range Coach (100% pure software on stock phones)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HybridSwarmSheet(
    onDismiss: () -> Unit,
    initialTab: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    val fabric by NetworkFabricManager.state.collectAsStateWithLifecycle()
    val hceState by AirChatHceService.state.collectAsStateWithLifecycle()
    val swarmState by SwarmTransferEngine.activeState.collectAsStateWithLifecycle()
    val lastFountainReceived by SwarmTransferEngine.lastFountainReceived.collectAsStateWithLifecycle()
    val beaconStats by CrowdBeaconRuntime.stats.collectAsStateWithLifecycle()
    val relayStatus by SwarmTransferEngine.relayClient.status.collectAsStateWithLifecycle()
    val hotspotManager = remember { MeshNetworkManager.hotspotManager }
    val hotspotInfo by (hotspotManager?.hotspotState
        ?: remember { kotlinx.coroutines.flow.MutableStateFlow(com.aetherweb.app.HotspotInfo()) })
        .collectAsStateWithLifecycle()
    val roomPin by (hotspotManager?.roomPin
        ?: remember { kotlinx.coroutines.flow.MutableStateFlow("123456") })
        .collectAsStateWithLifecycle()

    val lanDiscovery = remember { AppHybridRuntime.getLanDiscovery(context) }
    val lanPeers by lanDiscovery.peers.collectAsStateWithLifecycle()
    val lanRunning by lanDiscovery.isRunning.collectAsStateWithLifecycle()

    val muleManager = AppHybridRuntime.muleManager
    val muleCapsules by muleManager.capsules.collectAsStateWithLifecycle()
    val rfCoach = AppHybridRuntime.rfCoach
    var lastBench by remember { mutableStateOf<SwarmBenchmarkReport?>(null) }

    LaunchedEffect(Unit) {
        NetworkFabricManager.refresh(context, lanPeerCount = lanPeers.size)
    }

    // Zero-permission system file picker (Google Play compliant), streamed to cacheDir for multi-GB files
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val registered = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        ?: uri.lastPathSegment?.substringAfterLast('/')
                        ?: "airchat_drop.bin"
                    val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
                    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                    val dropDir = File(context.cacheDir, "shared_drops").apply { mkdirs() }
                    val outFile = File(dropDir, "${System.currentTimeMillis()}_$safeName")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        outFile.outputStream().buffered(64 * 1024).use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    } ?: return@runCatching null
                    SwarmTransferEngine.registerSharedFile(outFile, displayName, mime)
                }.getOrNull()
            }
            if (registered != null) {
                Toast.makeText(context, "Ready to drop: ${registered.fileName}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.hybrid_swarm_title),
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.hybrid_swarm_subtitle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("hybrid_sheet_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Clean Consumer Connection Status Bar (technical flags tucked behind tap)
            var showTechnical by remember { mutableStateOf(false) }
            Surface(
                onClick = { showTechnical = !showTechnical },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (fabric.keepsInternetAlive) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hybrid_fabric_banner")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (fabric.wifiConnected) Icons.Default.Wifi else Icons.Default.SignalCellularAlt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = when {
                                    fabric.wifiConnected && fabric.keepsInternetAlive -> "Connected • Internet stays on"
                                    fabric.wifiConnected -> "Connected on Wi-Fi"
                                    fabric.keepsInternetAlive -> "Ready • Mobile data stays on"
                                    else -> "Offline local mode"
                                },
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (showTechnical) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (showTechnical) "Hide details" else "Show details",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (showTechnical) {
                        Text(
                            text = "${fabric.preferredTransport.label} • ${fabric.reason}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FabricCapTag("STA+AP", fabric.staApConcurrencySupported)
                            FabricCapTag("STA+P2P", fabric.staLocalOnlyConcurrencySupported)
                            FabricCapTag("NAN", fabric.wifiAwareSupported)
                            FabricCapTag("NFC", fabric.nfcHceSupported && fabric.nfcEnabled)
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Mode Tabs
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(stringResource(R.string.hybrid_tab_connect), fontSize = 12.sp) },
                    modifier = Modifier.testTag("hybrid_tab_connect")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text(stringResource(R.string.hybrid_tab_swarm), fontSize = 12.sp) },
                    modifier = Modifier.testTag("hybrid_tab_swarm")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text(stringResource(R.string.hybrid_tab_beacon), fontSize = 12.sp) },
                    modifier = Modifier.testTag("hybrid_tab_beacon")
                )
            }

            Spacer(Modifier.height(10.dp))

            // Tab Body
            AnimatedContent(
                targetState = selectedTab,
                label = "hybrid_tab_content",
                modifier = Modifier.weight(1f)
            ) { tab ->
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    when (tab) {
                        0 -> item {
                            ZeroQrConnectTab(
                                fabric = fabric,
                                hceState = hceState,
                                hotspotInfo = hotspotInfo,
                                roomPin = roomPin,
                                lanPeers = lanPeers,
                                lanRunning = lanRunning,
                                relayStatus = relayStatus,
                                onToggleLan = {
                                    if (lanRunning) lanDiscovery.stop() else lanDiscovery.start()
                                },
                                onRotatePin = { hotspotManager?.rotateRoomPin() },
                                onDropLinkArm = { url -> AirChatHceService.armDropLink(url) },
                                onWifiTapArm = { ssid, pass -> AirChatHceService.armWifiTapToJoin(ssid, pass) },
                                onHceDisarm = { AirChatHceService.disarm() }
                            )
                        }
                        1 -> item {
                            SwarmDropTab(
                                swarmState = swarmState,
                                lastFountainReceivedBytes = lastFountainReceived?.size,
                                relayStatus = relayStatus,
                                lastBench = lastBench,
                                onPickFile = { filePicker.launch(arrayOf("*/*")) },
                                onRunBenchmark = {
                                    scope.launch {
                                        lastBench = withContext(Dispatchers.Default) {
                                            SwarmTransferEngine.runSelfBenchmark()
                                        }
                                    }
                                },
                                onBroadcastFountain = {
                                    scope.launch(Dispatchers.IO) {
                                        val m = swarmState.manifest
                                        val bytes = m?.let { SwarmTransferEngine.readChunk(it.dropId, 0) }
                                            ?: "AirChat Swarm Fountain Test".toByteArray()
                                        SwarmTransferEngine.broadcastFountainUdp(bytes, symbolSize = 512, repairRatio = 0.5)
                                    }
                                },
                                onConnectRelay = { url, room, pass ->
                                    AppHybridRuntime.connectAndPersistRelay(context, url, room, pass)
                                },
                                onDisconnectRelay = {
                                    AppHybridRuntime.disconnectAndDisableRelay(context)
                                }
                            )
                        }
                        else -> item {
                            CrowdBeaconTab(
                                muleCapsules = muleCapsules,
                                muleManager = muleManager,
                                rfCoach = rfCoach,
                                relayConnected = relayStatus.connected,
                                beaconStats = beaconStats,
                                onBroadcastBle = { msg, onSent ->
                                    val ble = MeshNetworkManager.bleMeshManager
                                    if (ble == null) {
                                        Toast.makeText(context, "BLE radio not initialized yet", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val payload = msg.toByteArray(Charsets.UTF_8)
                                        val key = "airchat-beacon-live".toByteArray(Charsets.UTF_8)
                                        ble.broadcastCrowdBeaconSlices(payload, key) { count ->
                                            scope.launch(Dispatchers.Main) { onSent(count) }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FabricCapTag(label: String, supported: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = if (supported) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (supported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = label,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = if (supported) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
    }
}
