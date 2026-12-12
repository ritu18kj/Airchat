package com.aetherweb.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.aetherweb.app.*
import com.aetherweb.app.ui.components.*

data class ActiveToolInfo(val toolId: String, val title: String, val code: String, val lang: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainChatScreen(
    viewModel: MeshViewModel,
    onLaunchLocationPermission: () -> Unit,
    deferOnboarding: Boolean = false
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val diagnosticEvents by viewModel.diagnosticEvents.collectAsStateWithLifecycle()
    val callLogs by viewModel.callLogs.collectAsStateWithLifecycle()
    // AirChat Lite Mode (or flavor) toggle state
    val isLite = uiState.isLiteMode || BuildConfig.FLAVOR == "lite"

    val locationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        if (permissions.values.any { it }) {
            // Location permission granted; location tracking will start on-demand when entering Radar tab
            viewModel.pingRadarLocation()
        }
    }
        
    var currentTab by remember { mutableStateOf("Chat") }
    var showVisualAssistScreen by remember { mutableStateOf(false) }
    var visualAssistPeerName by remember { mutableStateOf<String?>(null) }
    var showWebRtcVideoScreen by remember { mutableStateOf(false) }
    var webRtcRemoteMode by remember { mutableStateOf(false) }
    var webRtcRoomSlug by remember { mutableStateOf("home") }
    var webRtcExplicitHostIp by remember { mutableStateOf<String?>(null) }
    var webRtcAudioOnly by remember { mutableStateOf(false) }
    var showFamilyOnboarding by remember { mutableStateOf(false) }
    val intercomState by IntercomEngine.state.collectAsStateWithLifecycle()
    val familyHubState by FamilyHubManager.state.collectAsStateWithLifecycle()
    val dataGuardState by CellularBridgeClient.guardState.collectAsStateWithLifecycle()
    var showHotspotDialog by remember { mutableStateOf(false) }

    // Initialize Family Hub & trigger 15-second first-launch Home/Hotel setup cleanly after permission prompt
    LaunchedEffect(deferOnboarding) {
        FamilyHubManager.init(context)
        IntercomEngine.init(context, uiState.localUserName)
        if (!deferOnboarding && !FamilyHubManager.state.value.isOnboardingDone) {
            showFamilyOnboarding = true
        }
    }

    // Auto-start 3-floor Wi-Fi Intercom listener cleanly when awake
    LaunchedEffect(uiState.isAppSleeping) {
        if (!uiState.isAppSleeping) {
            IntercomEngine.init(context, uiState.localUserName)
            IntercomEngine.start(context)
        } else if (!IntercomEngine.state.value.isBackgroundAlwaysReady) {
            IntercomEngine.stop()
        }
    }
    var selectedQrTab by remember { mutableIntStateOf(0) }
    var showTransportsSheet by remember { mutableStateOf(false) }
    var showCrossPlatformHubDialog by remember { mutableStateOf(false) }
    var selectedHubTab by remember { mutableIntStateOf(0) }
    var clipboardDraftInput by remember { mutableStateOf("") }
    var showImportBackupDialog by remember { mutableStateOf(false) }
    var importBackupJsonText by remember { mutableStateOf("") }
    var selectedFileForQr by remember { mutableStateOf<java.io.File?>(null) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var selectedUser by remember { mutableStateOf<ChatMessage?>(null) }
    var showPanicWipeConfirmDialog by remember { mutableStateOf(false) }
    var showCallPickerSheet by remember { mutableStateOf(false) }
    var callPickerIsVideo by remember { mutableStateOf(false) }
    var showNoPeersDialog by remember { mutableStateOf(false) }
    var showCallOptionDialog by remember { mutableStateOf(false) }
    var showRoomPrivacyDialog by remember { mutableStateOf(false) }
    var showSafetySosDialog by remember { mutableStateOf(false) }

    val cdnFilePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: android.net.Uri? ->
        if (uri != null) {
            viewModel.shareFile(uri)
            android.widget.Toast.makeText(context, "Sharing file to Chat, Laptop Dock & Cloud Bridge...", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // Track which BLE-discovered SSID popup the user dismissed so we don't nag repeatedly
    var dismissedBlePopupSsid by remember { mutableStateOf<String?>(null) }

    // 1-Tap BLE-to-Wi-Fi Auto-Bridge Popup (Android 10 - Android 16)
    val discoveredSsid = uiState.discoveredHostSsid
    if (discoveredSsid != null &&
        discoveredSsid != dismissedBlePopupSsid &&
        !uiState.isHotspotActive &&
        !uiState.isWifiConnected
    ) {
        AlertDialog(
            onDismissRequest = { dismissedBlePopupSsid = discoveredSsid },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = WhatsAppGreen)
                    Spacer(Modifier.width(8.dp))
                    Text("📡 Nearby Wi-Fi Room Found", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Discovered high-speed mesh room over BLE:\n• Network: $discoveredSsid",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Tap Join Wi-Fi Room to upgrade from BLE to high-speed Wi-Fi for Calls, Video, and Fast File Sharing (no password typing needed).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (uiState.discoveredHostPwd == "PRIVATE") {
                        Text(
                            "🔒 Protected Room: Enter password in the Chat banner to join.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                if (uiState.discoveredHostPwd != "PRIVATE") {
                    Button(
                        onClick = {
                            dismissedBlePopupSsid = discoveredSsid
                            viewModel.connectToDiscoveredHotspot()
                            android.widget.Toast.makeText(context, "Connecting to $discoveredSsid...", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                    ) {
                        Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text("Join Wi-Fi Room", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { dismissedBlePopupSsid = discoveredSsid }) {
                    Text("Stay on BLE Chat")
                }
            }
        )
    }

    if (uiState.pendingSpectators.isNotEmpty()) {
        val req = uiState.pendingSpectators.first()
        val totalMembers = 1 + uiState.approvedSpectators.size + uiState.connectedNodes.size
        val isFull = uiState.roomCapacityLimit in 1..totalMembers
        AlertDialog(
            onDismissRequest = { viewModel.rejectSpectator(req.ip) },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = WhatsAppGreen)
                    Spacer(Modifier.width(8.dp))
                    Text("Web Guest Request")
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(req.describe())
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isFull) Color(0xFFFF5252).copy(alpha = 0.15f) else Color(0xFF25D366).copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, if (isFull) Color(0xFFFF5252) else WhatsAppGreen)
                    ) {
                        Text(
                            text = if (isFull) "⚠️ Room is currently FULL ($totalMembers/${uiState.roomCapacityLimit}). Approving will expand the limit."
                                   else "Capacity: $totalMembers/${if (uiState.roomCapacityLimit > 0) uiState.roomCapacityLimit else "Unlimited"} participants",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isFull) Color(0xFFFF8A80) else Color(0xFFE9EDEF)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (isFull) {
                            viewModel.setRoomCapacityLimit(totalMembers + 1)
                        }
                        viewModel.approveSpectator(req.ip)
                    }
                ) { Text(if (isFull) "Expand & Approve" else "Approve", color = WhatsAppGreen, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.rejectSpectator(req.ip) }) { Text("Reject", color = Color.Red) }
            }
        )
    }

    // Voice Room Phase 2: dashboard bottom sheet state (declared before first use).
    var showVoiceRoomSheet by remember { mutableStateOf(false) }

    // Voice Room Phase 1: named voice-join approval (profile attached, no raw IDs).
    if (uiState.pendingVoiceRequests.isNotEmpty()) {
        val req = uiState.pendingVoiceRequests.first()
        AlertDialog(
            onDismissRequest = { viewModel.rejectVoiceGuest(req.ip) },
            title = { Text("Voice Room Request") },
            text = { Text(req.describe()) },
            confirmButton = {
                TextButton(onClick = { viewModel.approveVoiceGuest(req.ip) }) { Text("Allow Voice") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.rejectVoiceGuest(req.ip) }) { Text("Deny", color = Color.Red) }
            }
        )
    }

    // Voice Room Phase 2: dashboard bottom sheet.
    if (showVoiceRoomSheet) {
        VoiceRoomSheet(
            onDismiss = { showVoiceRoomSheet = false },
            canHost = uiState.isHotspotActive,
            hostName = uiState.localUserName,
            peerId = com.aetherweb.app.MeshNetworkManager.localNodeId
        )
    }

    LaunchedEffect(uiState.isHotspotActive) {
        if (uiState.isHotspotActive) showHotspotDialog = true
        else showHotspotDialog = false
    }

    LaunchedEffect(uiState.webClientConnectedEvent) {
        if (uiState.webClientConnectedEvent) {
            showHotspotDialog = false
            viewModel.clearWebClientConnectedEvent()
        }
    }

    // Check if a game is active in fullscreen
    // Minimized flag lives in shared UI state so re-tapping a media card always re-opens it
    // (a local remember would stay true and swallow the second tap).
    val isGameMinimized = uiState.isSharedMediaMinimized
    val isGameActive = uiState.sharedMediaType != "none" && uiState.sharedMediaType.isNotEmpty()

    var showTopMenu by remember { mutableStateOf(false) }
    var showUnifiedConnectSheet by remember { mutableStateOf(false) }
    var showInternetBridgeDialog by remember { mutableStateOf(false) }
    var showRoomSetupDialog by remember { mutableStateOf(false) }
    var showRoomCapacityDialog by remember { mutableStateOf(false) }
    var roomSetupIsPrivate by remember { mutableStateOf(false) }
    var roomSetupCapacity by remember { mutableStateOf(5) }
    var roomSetupAutoSeal by remember { mutableStateOf(true) }
    var showRosterDialog by remember { mutableStateOf(false) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var profileNameInput by remember { mutableStateOf(uiState.localUserName) }
    var profileUsernameIdInput by remember { mutableStateOf(uiState.localUsernameId) }
    var profileIsPermanent by remember { mutableStateOf(uiState.isUsernamePermanent) }
    var profileIsGhost by remember { mutableStateOf(uiState.isGhostMode) }
    var profileAvatarPreset by remember { mutableStateOf(uiState.profileAvatarPreset) }
    var profileStatusBioInput by remember { mutableStateOf(uiState.profileStatusBio) }
    var profileSignatureColorHex by remember { mutableStateOf(uiState.profileSignatureColorHex) }
    var profileIceNotesInput by remember { mutableStateOf(uiState.iceEmergencyNotes) }
    var showMyQrDialog by remember { mutableStateOf(false) }

    var showSOSConfirmDialog by remember { mutableStateOf(false) }
    var sosCustomReasonInput by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            if (!isGameActive || isGameMinimized) {
                val isDmActive = uiState.activeDmPeerId != null
                val dmPeerId = uiState.activeDmPeerId
                val dmPeerName = if (dmPeerId != null) (uiState.knownUsers[dmPeerId] ?: "Peer_${dmPeerId.take(5)}") else ""
                val dmPeerHandle = if (dmPeerId != null) (uiState.knownUserIds[dmPeerId] ?: "@${dmPeerName.lowercase().replace(" ", "")}") else ""

                val connectedCount = uiState.connectedNodes.size + uiState.approvedSpectators.size
                val statusLabel = when {
                    uiState.isAppSleeping -> "💤 Sleeping • Radios OFF"
                    isDmActive -> "$dmPeerHandle • Private 1:1"
                    connectedCount > 0 -> "🟢 Connected • $connectedCount ${if (connectedCount == 1) "peer" else "peers"}"
                    uiState.isHotspotActive -> "🟢 Hotspot Active • 0 peers"
                    else -> "⚪ Standby • 0 peers"
                }
                val statusColor = when {
                    uiState.isAppSleeping -> Color(0xFF9FA8DA)
                    isDmActive -> WhatsAppCheckmarkBlue
                    uiState.isGhostMode -> Color(0xFFB388FF)
                    connectedCount > 0 || uiState.isHotspotActive -> WhatsAppGreen
                    else -> WhatsAppSubtleText
                }

                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (!isDmActive) {
                                        showRosterDialog = true
                                    }
                                }
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (isDmActive) Color(0xFF203540) else WhatsAppOutgoingDark)
                                    .clickable {
                                        if (!isDmActive) {
                                            showProfileDialog = true
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    if (isDmActive) Icons.Default.Person else Icons.Default.AccountCircle,
                                    contentDescription = if (isDmActive) "DM Peer" else "Profile",
                                    tint = if (isDmActive) WhatsAppGreen else Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = if (isDmActive) dmPeerName else uiState.localUsernameId.ifBlank { "@airchat" },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFE9EDEF),
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                    if (isDmActive) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            Icons.Default.Lock,
                                            contentDescription = "Private DM",
                                            tint = WhatsAppCheckmarkBlue,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    } else if (uiState.isRoomSealed || uiState.isPrivateRoom) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            Icons.Default.Lock,
                                            contentDescription = if (uiState.isRoomSealed) "Room Sealed" else "PIN Protected",
                                            tint = if (uiState.isRoomSealed) Color(0xFFFF5252) else WhatsAppGreen,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusColor,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        if (isDmActive) {
                            IconButton(
                                onClick = { viewModel.clearDmPeer() },
                                modifier = Modifier.size(40.dp).testTag("dm_back_button")
                            ) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Back to Public Room", tint = Color.White)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = if (uiState.isEmergencyMode) Color(0xFFB71C1C) else Color(0xFF1F2C34)
                    ),
                    actions = {
                        // Unified + Connect Top-Bar Pill (consolidates Nearby Mesh, Laptop Drop, and 6-Digit PIN Bridge)
                        val isInternetOn = uiState.isCloudBridgeEnabled
                        val isMeshActive = connectedCount > 0 || uiState.isHotspotActive
                        val pillDotColor = when {
                            uiState.isAppSleeping -> Color(0xFF9FA8DA)
                            isMeshActive -> WhatsAppGreen
                            isInternetOn -> Color(0xFF38BDF8)
                            else -> WhatsAppGreen
                        }
                        val pillText = when {
                            uiState.isAppSleeping -> "Sleep"
                            connectedCount > 0 -> "$connectedCount Connected"
                            uiState.isHotspotActive -> "Hosting"
                            isInternetOn -> "PIN ${uiState.webSessionPin.ifBlank { "Active" }}"
                            else -> "+ Connect"
                        }
                        Surface(
                            onClick = { showUnifiedConnectSheet = true },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isMeshActive) Color(0xFF0F2E22) else Color(0xFF131C21),
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isMeshActive -> WhatsAppGreen.copy(alpha = 0.7f)
                                    isInternetOn -> Color(0xFF38BDF8).copy(alpha = 0.65f)
                                    else -> WhatsAppGreen.copy(alpha = 0.45f)
                                }
                            ),
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .testTag("header_connect_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(pillDotColor)
                                )
                                Text(
                                    text = pillText,
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (uiState.isEmergencyMode) {
                            IconButton(
                                onClick = { showSafetySosDialog = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = "Active Emergency SOS",
                                    tint = Color.Yellow,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                if (uiState.connectedNodes.isEmpty()) {
                                    showNoPeersDialog = true
                                } else {
                                    showCallOptionDialog = true
                                }
                            },
                            modifier = Modifier.size(40.dp).testTag("header_call_button")
                        ) {
                            Icon(Icons.Default.Call, contentDescription = "Start Call", tint = Color(0xFFE9EDEF), modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = { showTopMenu = true },
                            modifier = Modifier.size(40.dp).testTag("header_more_button")
                        ) {
                            Icon(Icons.Default.MoreVert, "More Options", tint = Color(0xFFE9EDEF), modifier = Modifier.size(20.dp))
                        }
                        DropdownMenu(
                            expanded = showTopMenu,
                            onDismissRequest = { showTopMenu = false }
                        ) {
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Default.Sensors, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(19.dp)) },
                                text = { Text("Announce", fontWeight = FontWeight.Medium) },
                                onClick = {
                                    showTopMenu = false
                                    viewModel.announceIdentityNow()
                                    android.widget.Toast.makeText(context, "Announced ${uiState.localUsernameId}", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, tint = if (uiState.isAppSleeping) Color(0xFF9FA8DA) else Color(0xFFE9EDEF), modifier = Modifier.size(19.dp)) },
                                text = { Text("Settings", fontWeight = FontWeight.Medium) },
                                onClick = {
                                    showTopMenu = false
                                    showTransportsSheet = true
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, tint = Color(0xFFE9EDEF), modifier = Modifier.size(19.dp)) },
                                text = { Text("Profile", fontWeight = FontWeight.Medium) },
                                onClick = {
                                    showTopMenu = false
                                    showProfileDialog = true
                                }
                            )
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (!isGameActive || isGameMinimized) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.background,
                    tonalElevation = 8.dp
                ) {
                    NavigationBarItem(
                        selected = currentTab == "Chat",
                        onClick = { currentTab = "Chat" },
                        icon = { Icon(Icons.Default.Chat, contentDescription = "Chats") },
                        label = { Text("Chats") },
                        modifier = Modifier.testTag("nav_tab_chat")
                    )
                    NavigationBarItem(
                        selected = currentTab == "Vault" || currentTab == "Arcade" || currentTab == "Media",
                        onClick = { currentTab = "Vault" },
                        icon = { Icon(Icons.Default.FolderShared, contentDescription = "Vault & Share") },
                        label = { Text("Vault") },
                        modifier = Modifier.testTag("nav_tab_vault")
                    )
                    NavigationBarItem(
                        selected = currentTab == "Calls",
                        onClick = { currentTab = "Calls" },
                        icon = {
                            val missedCount = callLogs.count { it.callType == "MISSED" }
                            if (missedCount > 0) {
                                BadgedBox(
                                    badge = { Badge { Text(missedCount.toString()) } }
                                ) {
                                    Icon(Icons.Default.Call, contentDescription = "Calls & Visual Assist")
                                }
                            } else {
                                Icon(Icons.Default.Call, contentDescription = "Calls & Visual Assist")
                            }
                        },
                        label = { Text("Calls") },
                        modifier = Modifier.testTag("nav_tab_calls")
                    )
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
            // Only show a compact wake strip when Master Sleep is ON; awake users get full screen space.
            if (uiState.isAppSleeping) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1A237E))
                        .clickable { viewModel.toggleAppSleep() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "💤 Sleeping — all mesh radios OFF",
                        color = Color(0xFFE9EDEF),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "TAP TO WAKE",
                        color = Color(0xFF00E676),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (uiState.isHotspotActive && uiState.hotspotSsid.isNotBlank() && (!isGameActive || isGameMinimized)) {
                var revealBannerPwd by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF131C21))
                        .clickable {
                            selectedQrTab = 1
                            showHotspotDialog = true
                        }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.WifiTethering,
                            contentDescription = null,
                            tint = WhatsAppGreen,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "${uiState.hotspotSsid}  •  ${if (revealBannerPwd) uiState.hotspotPassword else "••••••••"}  •  🛡️ ${dataGuardState.usedKb}KB/${dataGuardState.budgetCapMb}MB",
                            color = Color(0xFFE9EDEF),
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { revealBannerPwd = !revealBannerPwd },
                            modifier = Modifier.size(48.dp).testTag("banner_toggle_hotspot_pwd")
                        ) {
                            Icon(
                                if (revealBannerPwd) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (revealBannerPwd) "Hide Password" else "Show Password",
                                tint = Color(0xFFD1D7DB),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { viewModel.copyHotspotInfoToClipboard(context) },
                            modifier = Modifier.size(48.dp).testTag("banner_copy_hotspot_pwd")
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = "Copy Wi-Fi & Password",
                                tint = WhatsAppGreen,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                selectedQrTab = 1
                                showHotspotDialog = true
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Default.QrCode2,
                                contentDescription = "Show Hotspot QR",
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (isGameActive && !isGameMinimized) {
                BackHandler {
                    viewModel.setSharedMediaMinimized(true)
                }
                // Game Fullscreen View
                Column(modifier = Modifier.fillMaxSize()) {
                    // Action Buttons for Game (Top Bar)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(8.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.TextButton(
                            onClick = { 
                                viewModel.setSharedMediaMinimized(true)
                                currentTab = "Arcade" 
                            }
                        ) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Back to Chat", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Minimize", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        
                        Text(
                            text = uiState.sharedMediaType.uppercase(),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        
                        androidx.compose.material3.TextButton(
                            onClick = { 
                                // End the game globally
                                viewModel.setSharedMedia("none", "", "collaborative", 0)
                                currentTab = "Arcade" 
                            }
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "End Session", tint = androidx.compose.ui.graphics.Color(0xFFEF5350))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("End", color = androidx.compose.ui.graphics.Color(0xFFEF5350))
                        }
                    }
                    SharedMediaScreen(
                        uiState = uiState,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
            } else {
                // Tab Views (Clean 3-Tab AirChat Identity: Chats · Vault · Calls)
                when (currentTab) {
                    "Chat" -> {
                        ChatTab(
                            uiState = uiState,
                            viewModel = viewModel,
                            onUserClick = { selectedUser = it },
                            onNavigateToFeed = { currentTab = "Vault" },
                            onOpenConnectDoor = { mode ->
                                selectedQrTab = mode
                                showHotspotDialog = true
                            }
                        )
                    }
                    "Calls" -> {
                        androidx.activity.compose.BackHandler { currentTab = "Chat" }
                        CallsTabScreen(
                            uiState = uiState,
                            callLogs = callLogs,
                            onInitiateCall = { peerId, peerName, isVideo ->
                                if (isVideo) {
                                    visualAssistPeerName = peerName
                                    showVisualAssistScreen = true
                                } else {
                                    val activeSocketIp = com.aetherweb.app.MeshNetworkManager.wifiSocketManager?.activeConnections?.keys?.firstOrNull()
                                    val peerIp = activeSocketIp
                                        ?: uiState.discoveredHostIp?.takeIf { it.isNotBlank() }
                                        ?: if (uiState.isHotspotActive) "" else "192.168.49.1"
                                    CallManager.initiateCall(peerId, peerName, peerIp, false) { payload ->
                                        com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                                        com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                                    }
                                }
                            },
                            onOpenVoiceRoom = { showVoiceRoomSheet = true },
                            onOpenVisualAssist = { peerName ->
                                visualAssistPeerName = peerName
                                showVisualAssistScreen = true
                            },
                            onOpenWebRtcVideo = { remote ->
                                webRtcRemoteMode = remote
                                webRtcRoomSlug = "home"
                                webRtcExplicitHostIp = null
                                webRtcAudioOnly = false
                                showWebRtcVideoScreen = true
                            },
                            onRingRoomPeer = { peer, isVideo ->
                                val outgoing = IntercomEngine.ringPeer(context, peer, isVideo)
                                webRtcRemoteMode = false
                                webRtcRoomSlug = outgoing.roomSlug
                                webRtcExplicitHostIp = "127.0.0.1"
                                webRtcAudioOnly = !isVideo
                                showWebRtcVideoScreen = true
                            },
                            onOpenFamilySetup = { showFamilyOnboarding = true }
                        )
                    }
                    "Radar" -> {
                        androidx.activity.compose.BackHandler { currentTab = "Chat" }
                        RadarScreen(
                            viewModel = viewModel,
                            onOpenDm = { peerId, peerName ->
                                viewModel.startDmFromRadar(peerId, peerName)
                                currentTab = "Chat"
                            }
                        )
                    }
                    "Vault", "Arcade" -> {
                        androidx.activity.compose.BackHandler { currentTab = "Chat" }
                        VaultAndToolsTab(
                            uiState = uiState,
                            viewModel = viewModel,
                            onShareFileClick = { cdnFilePickerLauncher.launch("*/*") },
                            onShowFileQr = { selectedFileForQr = it }
                        )
                    }
                }
            }
            }
        }
        
        // Uber-Style 6-Digit PIN Verification Gate for Client APKs
        if (uiState.isClientPinLocked && !uiState.isHotspotActive) {
            var clientPinGateInput by remember { mutableStateOf("") }
            var pinGateError by remember { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { /* Mandatory gate while locked */ },
                icon = {
                    Icon(Icons.Default.Lock, contentDescription = "6-Digit Room Lock", tint = WhatsAppGreen, modifier = Modifier.size(36.dp))
                },
                title = {
                    Text("🔒 6-Digit Room Access Code", fontWeight = FontWeight.Bold)
                },
                text = {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "The Host enabled a 6-Digit Verification Lock for this room. Enter the 6-digit code shown on the Host phone to unlock chat:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = clientPinGateInput,
                            onValueChange = {
                                if (it.length <= 6 && it.all { ch -> ch.isDigit() }) {
                                    clientPinGateInput = it
                                    pinGateError = null
                                }
                            },
                            label = { Text("6-Digit Code") },
                            placeholder = { Text("• • • • • •") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (pinGateError != null) {
                            Text(pinGateError!!, color = Color(0xFFFF5252), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (viewModel.verifyClientPinGate(clientPinGateInput)) {
                                pinGateError = null
                                android.widget.Toast.makeText(context, "🔓 6-Digit Code Verified!", android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                pinGateError = "Incorrect 6-digit code. Check the Host phone screen."
                            }
                        },
                        enabled = clientPinGateInput.length >= 4,
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                    ) {
                        Text("Verify & Unlock", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        if (showRoomSetupDialog) {
            AlertDialog(
                onDismissRequest = { showRoomSetupDialog = false },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = WhatsAppGreen)
                        Spacer(Modifier.width(8.dp))
                        Text("Mesh Room Security & Capacity", fontWeight = FontWeight.Bold)
                    }
                },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            "Configure room capacity and anti-surveillance locks before starting your offline mesh network.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // 1. Room Visibility
                        Text("1. Visibility & Key Exchange", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !roomSetupIsPrivate,
                                onClick = { roomSetupIsPrivate = false },
                                label = { Text("Public (Open)", style = MaterialTheme.typography.labelSmall) },
                                leadingIcon = { Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = roomSetupIsPrivate,
                                onClick = { roomSetupIsPrivate = true },
                                label = { Text("Private (Hidden)", style = MaterialTheme.typography.labelSmall) },
                                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // 2. Member Capacity Limit
                        Text("2. Member Capacity Limit (5-10)", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                        Text(
                            "Sets a strict cap on participants so no government, police, or unauthorized eavesdroppers can enter or view conversation.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(5 to "5 (Stealth)", 8 to "8", 10 to "10", 0 to "Unlimited").forEach { (cap, label) ->
                                FilterChip(
                                    selected = roomSetupCapacity == cap,
                                    onClick = { roomSetupCapacity = cap },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        // Custom Stepper
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Custom Limit (2-20):", style = MaterialTheme.typography.bodySmall)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { if (roomSetupCapacity > 2) roomSetupCapacity-- else roomSetupCapacity = 2 },
                                    enabled = roomSetupCapacity > 0
                                ) { Text("➖", fontWeight = FontWeight.Bold) }
                                Text(
                                    if (roomSetupCapacity > 0) "$roomSetupCapacity Members" else "Unlimited",
                                    fontWeight = FontWeight.Bold,
                                    color = WhatsAppGreen
                                )
                                TextButton(
                                    onClick = { if (roomSetupCapacity in 1..19) roomSetupCapacity++ else roomSetupCapacity = 5 }
                                ) { Text("➕", fontWeight = FontWeight.Bold) }
                            }
                        }

                        // 3. Auto-Seal Switch
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Auto-Seal When Full", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                    Text("Locks room automatically once capacity is reached so no surveillance node can join.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = roomSetupAutoSeal,
                                    onCheckedChange = { roomSetupAutoSeal = it }
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.toggleHotspot(
                                isPrivate = roomSetupIsPrivate,
                                capacityLimit = roomSetupCapacity,
                                autoSeal = roomSetupAutoSeal
                            )
                            selectedQrTab = 1
                            showRoomSetupDialog = false
                            showHotspotDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                    ) {
                        Text("Start Protected Room", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showRoomSetupDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showRoomCapacityDialog) {
            val totalMembers = 1 + uiState.connectedNodes.size + uiState.approvedSpectators.size
            var customCapInput by remember { mutableStateOf(if (uiState.roomCapacityLimit > 0) uiState.roomCapacityLimit else 5) }

            AlertDialog(
                onDismissRequest = { showRoomCapacityDialog = false },
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (uiState.isRoomSealed) Icons.Default.Lock else Icons.Default.Group,
                                contentDescription = null,
                                tint = if (uiState.isRoomSealed) Color(0xFFFF5252) else WhatsAppGreen,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Room Limit", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        }
                        Surface(
                            color = if (uiState.isRoomSealed) Color(0xFFB71C1C).copy(alpha = 0.25f) else Color(0xFF1F2C34),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = if (uiState.isRoomSealed) "Locked" else "$totalMembers / ${if (uiState.roomCapacityLimit > 0) uiState.roomCapacityLimit else "∞"}",
                                color = if (uiState.isRoomSealed) Color(0xFFFF8A80) else WhatsAppGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { viewModel.toggleRoomSeal() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (uiState.isRoomSealed) WhatsAppGreen else Color(0xFFB71C1C)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                if (uiState.isRoomSealed) Icons.Default.LockOpen else Icons.Default.Lock,
                                contentDescription = null,
                                tint = if (uiState.isRoomSealed) Color.Black else Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (uiState.isRoomSealed) "Unlock Room" else "Lock Room",
                                fontWeight = FontWeight.Bold,
                                color = if (uiState.isRoomSealed) Color.Black else Color.White
                            )
                        }

                        // Clean single-line capacity pills (never wrap on small screens)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(5 to "5", 8 to "8", 10 to "10", 0 to "∞").forEach { (cap, label) ->
                                val selected = uiState.roomCapacityLimit == cap
                                Surface(
                                    onClick = {
                                        viewModel.setRoomCapacityLimit(cap)
                                        if (cap > 0) customCapInput = cap
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) WhatsAppGreen else Color(0xFF1F2C34),
                                    border = BorderStroke(1.dp, if (selected) WhatsAppGreen else Color(0xFF2B3B45)),
                                    modifier = Modifier.weight(1f).height(38.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = label,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = if (selected) Color.Black else Color.White,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }

                        // Compact Stepper
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Custom", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconButton(
                                    onClick = {
                                        if (customCapInput > 2) {
                                            customCapInput--
                                            viewModel.setRoomCapacityLimit(customCapInput)
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "Decrease", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                                Text(
                                    text = if (uiState.roomCapacityLimit > 0) "${uiState.roomCapacityLimit}" else "∞",
                                    fontWeight = FontWeight.Bold,
                                    color = WhatsAppGreen,
                                    fontSize = 15.sp
                                )
                                IconButton(
                                    onClick = {
                                        if (customCapInput < 20) {
                                            customCapInput++
                                            viewModel.setRoomCapacityLimit(customCapInput)
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Increase", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        // Single-line Auto-lock toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Auto-lock when full", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                            Switch(
                                checked = uiState.autoLockWhenFull,
                                onCheckedChange = { viewModel.toggleAutoLockWhenFull(it) }
                            )
                        }

                        HorizontalDivider(color = Color(0xFF23323B))

                        // Compact Members list
                        Text("Members ($totalMembers)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, color = WhatsAppSubtleText)

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Person, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "${uiState.localUserName} (You)",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text("Host", color = WhatsAppGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        uiState.connectedNodes.forEach { node ->
                            val displayName = uiState.knownUsers[node.id] ?: node.name
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Wifi, contentDescription = null, tint = Color(0xFF53BDEB), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = displayName,
                                    color = Color.White,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { viewModel.kickParticipant(node.id, displayName) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("Kick", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }

                        uiState.approvedSpectators.forEach { guestIp ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Laptop, contentDescription = null, tint = Color(0xFFFFB74D), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = guestIp,
                                    color = Color.White,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { viewModel.kickParticipant(guestIp, guestIp) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("Kick", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }

                        if (uiState.kickedIps.isNotEmpty()) {
                            HorizontalDivider(color = Color(0xFF23323B))
                            Text("Blocked (${uiState.kickedIps.size})", fontWeight = FontWeight.Bold, color = Color(0xFFFF5252), style = MaterialTheme.typography.labelMedium)
                            uiState.kickedIps.forEach { blockedIp ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(blockedIp, style = MaterialTheme.typography.bodySmall, color = Color.Gray, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { viewModel.unblockParticipant(blockedIp) }) {
                                        Text("Unblock", color = WhatsAppGreen, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showRoomCapacityDialog = false }) {
                        Text("Done", color = WhatsAppGreen, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
        
        if (showProfileDialog) {
            AlertDialog(
                onDismissRequest = { showProfileDialog = false },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.AccountCircle,
                            contentDescription = null,
                            tint = WhatsAppGreen,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Profile & Username ID", fontWeight = FontWeight.Bold)
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // WhatsApp Style Circular Avatar Header & Selected Preset Badge
                        val avatarPresets = listOf(
                            Pair("avatar_cyber", "🤖 Cyber"),
                            Pair("avatar_dj", "🎧 DJ"),
                            Pair("avatar_hacker", "💻 Hacker"),
                            Pair("avatar_radio", "📻 Radio"),
                            Pair("avatar_medic", "🩺 Medic"),
                            Pair("avatar_gamer", "🎮 Gamer"),
                            Pair("avatar_scout", "🧭 Scout"),
                            Pair("avatar_ghost", "👻 Ghost")
                        )
                        val activeAvatarEmoji = avatarPresets.find { it.first == profileAvatarPreset }?.second?.take(2) ?: "🤖"

                        Box(contentAlignment = Alignment.BottomEnd) {
                            Box(
                                modifier = Modifier
                                    .size(80.dp)
                                    .clip(CircleShape)
                                    .background(WhatsAppOutgoingDark)
                                    .border(2.dp, Color(android.graphics.Color.parseColor(profileSignatureColorHex)), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = activeAvatarEmoji,
                                    fontSize = 36.sp
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(Color(android.graphics.Color.parseColor(profileSignatureColorHex))),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = profileNameInput.firstOrNull()?.uppercase() ?: "U",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Black
                                )
                            }
                        }

                        // Avatar Presets Quick Picker Carousel
                        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "SELECT AVATAR PERSONA",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = WhatsAppSubtleText
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            androidx.compose.foundation.lazy.LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            ) {
                                items(avatarPresets.size) { idx ->
                                    val (key, label) = avatarPresets[idx]
                                    val isSelected = profileAvatarPreset == key
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { profileAvatarPreset = key },
                                        label = { Text(label, fontSize = 11.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = Color(android.graphics.Color.parseColor(profileSignatureColorHex)).copy(alpha = 0.25f),
                                            selectedLabelColor = Color(android.graphics.Color.parseColor(profileSignatureColorHex))
                                        )
                                    )
                                }
                            }
                        }

                        // MESH NODE REPUTATION & ROLE BANNER
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF141F26)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "📡 Node #${com.aetherweb.app.MeshNetworkManager.localNodeId.take(8).uppercase()}",
                                        color = Color(0xFF53BDEB),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "🟢 Active Relay",
                                        color = WhatsAppGreen,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.sp
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceAround
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Relayed Packets", fontSize = 10.sp, color = WhatsAppSubtleText)
                                        Text("${uiState.packetsRoutedCount} 📦", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Arcade Trophies", fontSize = 10.sp, color = WhatsAppSubtleText)
                                        Text("${uiState.arcadeWinsCount} 🏆", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFD700))
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Mesh Karma", fontSize = 10.sp, color = WhatsAppSubtleText)
                                        Text("Mesh Hero 🎖️", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF00E5FF))
                                    }
                                }
                            }
                        }

                        // Display Name (WhatsApp Style)
                        OutlinedTextField(
                            value = profileNameInput,
                            onValueChange = { profileNameInput = it },
                            label = { Text("Display Name (WhatsApp)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            leadingIcon = {
                                Icon(Icons.Default.Person, contentDescription = null, tint = WhatsAppGreen)
                            },
                            supportingText = {
                                Text("Visible to everyone in mesh group chats and room roster", fontSize = 11.sp)
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = WhatsAppGreen,
                                focusedLabelColor = WhatsAppGreen,
                                cursorColor = WhatsAppGreen
                            )
                        )

                        // Username ID (@handle - Instagram Style)
                        OutlinedTextField(
                            value = profileUsernameIdInput,
                            onValueChange = { input ->
                                val clean = input.trim().lowercase().replace("[^a-z0-9_@]".toRegex(), "")
                                profileUsernameIdInput = if (clean.startsWith("@") || clean.isEmpty()) clean else "@$clean"
                            },
                            label = { Text("Username ID (Instagram Handle)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            leadingIcon = {
                                Icon(Icons.Default.AlternateEmail, contentDescription = null, tint = Color(0xFF53BDEB))
                            },
                            trailingIcon = {
                                TextButton(
                                    onClick = {
                                        profileUsernameIdInput = viewModel.generateRandomHandle()
                                    }
                                ) {
                                    Text("🎲 Roll", color = WhatsAppGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            },
                            supportingText = {
                                Text("Your unique handle for @mentions, tagging, and direct calling", fontSize = 11.sp)
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFF53BDEB),
                                focusedLabelColor = Color(0xFF53BDEB),
                                cursorColor = Color(0xFF53BDEB)
                            )
                        )

                        // CUSTOM STATUS / BIO MESSAGE WITH QUICK PILLS
                        Column(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = profileStatusBioInput,
                                onValueChange = { profileStatusBioInput = it },
                                label = { Text("Mesh Status / Bio Broadcast") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                leadingIcon = {
                                    Icon(Icons.Default.Info, contentDescription = null, tint = Color(0xFF00E5FF))
                                },
                                supportingText = {
                                    Text("Broadcasted to all mesh peers in the room roster", fontSize = 11.sp)
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFF00E5FF),
                                    focusedLabelColor = Color(0xFF00E5FF),
                                    cursorColor = Color(0xFF00E5FF)
                                )
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val quickStatuses = listOf("🎧 DJing Beats", "♟️ Want Chess", "⚡ High Battery", "🚨 Off-Grid SOS", "🟢 Online Mesh")
                            androidx.compose.foundation.lazy.LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(quickStatuses.size) { sIdx ->
                                    val status = quickStatuses[sIdx]
                                    AssistChip(
                                        onClick = { profileStatusBioInput = status },
                                        label = { Text(status, fontSize = 10.sp) }
                                    )
                                }
                            }
                        }

                        // SIGNATURE CHAT ACCENT COLOR PICKER
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "SIGNATURE CHAT BUBBLE ACCENT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = WhatsAppSubtleText
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            val signatureColors = listOf(
                                Pair("#25D366", "Emerald"),
                                Pair("#00E5FF", "Cyber Cyan"),
                                Pair("#FF007F", "Neon Pink"),
                                Pair("#B388FF", "Electric Violet"),
                                Pair("#FFB300", "Sunset Amber")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                signatureColors.forEach { (hex, name) ->
                                    val color = Color(android.graphics.Color.parseColor(hex))
                                    val isSelected = profileSignatureColorHex.equals(hex, ignoreCase = true)
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(color)
                                            .border(
                                                width = if (isSelected) 3.dp else 1.dp,
                                                color = if (isSelected) Color.White else Color.Transparent,
                                                shape = CircleShape
                                            )
                                            .clickable { profileSignatureColorHex = hex },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isSelected) {
                                            Icon(Icons.Default.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }

                        // INSTANT QR CODE IDENTITY SHARING BUTTON
                        OutlinedButton(
                            onClick = {
                                showMyQrDialog = true
                                // Power saving: web server starts on-demand when user shares QR
                                viewModel.startWebServerForSharing()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF00E5FF)),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00E5FF))
                        ) {
                            Icon(Icons.Default.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Show Personal Mesh Identity QR Code", fontWeight = FontWeight.Bold)
                        }

                        // Profile Mode Selection (WhatsApp Permanent vs Instagram/Guest Temporary)
                        Text(
                            text = "ACCOUNT IDENTITY MODE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = WhatsAppSubtleText,
                            modifier = Modifier.align(Alignment.Start)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Permanent Card (WhatsApp)
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { profileIsPermanent = true },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (profileIsPermanent) WhatsAppOutgoingDark else Color(0xFF1F2C34)
                                ),
                                border = if (profileIsPermanent) androidx.compose.foundation.BorderStroke(2.dp, WhatsAppGreen) else null
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            if (profileIsPermanent) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (profileIsPermanent) WhatsAppGreen else WhatsAppSubtleText,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            "Permanent",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = Color(0xFFE9EDEF)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        "WhatsApp style. Saved locally across reboots.",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = WhatsAppSubtleText,
                                        lineHeight = 13.sp
                                    )
                                }
                            }

                            // Temporary Card (Instagram/Guest Burner)
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { profileIsPermanent = false },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (!profileIsPermanent) Color(0xFF332712) else Color(0xFF1F2C34)
                                ),
                                border = if (!profileIsPermanent) androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFFF9800)) else null
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            if (!profileIsPermanent) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (!profileIsPermanent) Color(0xFFFF9800) else WhatsAppSubtleText,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            "Temporary",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = Color(0xFFE9EDEF)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        "Guest / Burner. Identity wiped on exit.",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = WhatsAppSubtleText,
                                        lineHeight = 13.sp
                                    )
                                }
                            }
                        }

                        // Ghost Mode Storage Setting (Ephemeral RAM-Only vs Stored in Room)
                        Text(
                            text = "CHAT STORAGE & HISTORY PRIVACY",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = WhatsAppSubtleText,
                            modifier = Modifier.align(Alignment.Start)
                        )

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { profileIsGhost = !profileIsGhost },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (profileIsGhost) Color(0xFF261D38) else Color(0xFF1F2C34)
                            ),
                            border = if (profileIsGhost) androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFFB388FF)) else null
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (profileIsGhost) Icons.Default.VisibilityOff else Icons.Default.Save,
                                    contentDescription = null,
                                    tint = if (profileIsGhost) Color(0xFFB388FF) else WhatsAppSubtleText,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            if (profileIsGhost) "👻 Ghost Mode (Active)" else "💾 Persistent Storage (Default)",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = if (profileIsGhost) Color(0xFFD1C4E9) else Color(0xFFE9EDEF)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        if (profileIsGhost) "RAM-only! Zero Room SQLite disk writes. Vanishes on app close."
                                        else "Messages saved locally in Room database across app restarts.",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = WhatsAppSubtleText,
                                        lineHeight = 13.sp
                                    )
                                }
                                Switch(
                                    checked = profileIsGhost,
                                    onCheckedChange = { profileIsGhost = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color(0xFFB388FF),
                                        checkedTrackColor = Color(0xFF5E35B1),
                                        uncheckedThumbColor = WhatsAppSubtleText,
                                        uncheckedTrackColor = Color(0xFF121B22)
                                    )
                                )
                            }
                        }

                        // EMERGENCY ICE (IN CASE OF EMERGENCY) DETAILS
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF261212)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0xFFE53935).copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFF5252), modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("OFFLINE ICE (EMERGENCY MEDICAL & CONTACT)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF5252))
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(
                                    value = profileIceNotesInput,
                                    onValueChange = { profileIceNotesInput = it },
                                    placeholder = { Text("Blood Type, Emergency phone, allergies...", fontSize = 11.sp, color = Color.Gray) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = Color(0xFFFF5252),
                                        unfocusedBorderColor = Color.Transparent
                                    )
                                )
                            }
                        }

                        // Live Chat Preview Card
                        val sigColor = try { Color(android.graphics.Color.parseColor(profileSignatureColorHex)) } catch(e: Exception) { WhatsAppGreen }
                        Card(
                            colors = CardDefaults.cardColors(containerColor = WhatsAppChatBackgroundDark),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, sigColor.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    "LIVE CHAT PREVIEW (SIGNATURE ACCENT)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = WhatsAppSubtleText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Surface(
                                    color = WhatsAppOutgoingDark,
                                    shape = RoundedCornerShape(topStart = 14.dp, topEnd = 2.dp, bottomStart = 14.dp, bottomEnd = 14.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, sigColor.copy(alpha = 0.6f)),
                                    modifier = Modifier.align(Alignment.End)
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = if (profileNameInput.isNotBlank()) profileNameInput else "Me",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = sigColor
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = if (profileUsernameIdInput.isNotBlank()) profileUsernameIdInput else "@user",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFF8696A0),
                                                fontSize = 11.sp
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "Connected to offline mesh chat!",
                                            color = Color(0xFFE9EDEF),
                                            fontSize = 14.sp
                                        )
                                        Row(
                                            modifier = Modifier.align(Alignment.End),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("12:00", fontSize = 10.sp, color = WhatsAppSubtleText)
                                            Spacer(modifier = Modifier.width(3.dp))
                                            Icon(
                                                Icons.Default.DoneAll,
                                                contentDescription = null,
                                                modifier = Modifier.size(13.dp),
                                                tint = WhatsAppCheckmarkBlue
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    val sigColor = try { Color(android.graphics.Color.parseColor(profileSignatureColorHex)) } catch(e: Exception) { WhatsAppGreen }
                    Button(
                        onClick = {
                            if (profileNameInput.isNotBlank()) {
                                viewModel.updateFullProfile(
                                    newName = profileNameInput.trim(),
                                    newUsernameId = profileUsernameIdInput.trim(),
                                    avatarPreset = profileAvatarPreset,
                                    statusBio = profileStatusBioInput.trim(),
                                    signatureColorHex = profileSignatureColorHex,
                                    iceNotes = profileIceNotesInput.trim(),
                                    isPermanent = profileIsPermanent
                                )
                            }
                            viewModel.setGhostMode(profileIsGhost)
                            showProfileDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = sigColor)
                    ) {
                        Text("Save & Apply", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { showProfileDialog = false }) { Text("Cancel") }
                }
            )
        }

        // OFFLINE PERSONAL MESH IDENTITY QR CODE MODAL
        if (showMyQrDialog) {
            AlertDialog(
                onDismissRequest = { showMyQrDialog = false },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.QrCode, contentDescription = null, tint = Color(0xFF00E5FF))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Personal Mesh Identity QR", fontWeight = FontWeight.Bold)
                    }
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Scan to add $profileNameInput ($profileUsernameIdInput) to mesh contacts offline.",
                            fontSize = 12.sp,
                            color = WhatsAppSubtleText,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        val myQrContent = "aether://node/${com.aetherweb.app.MeshNetworkManager.localNodeId}?name=${profileNameInput.replace(" ", "%20")}&handle=${profileUsernameIdInput}&ip=${uiState.hotspotIp}"
                        Box(
                            modifier = Modifier
                                .size(210.dp)
                                .background(Color.White, RoundedCornerShape(12.dp))
                                .padding(10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            com.aetherweb.app.QRCodeImage(
                                content = myQrContent,
                                modifier = Modifier.size(190.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Node ID: #${com.aetherweb.app.MeshNetworkManager.localNodeId.take(12).uppercase()}",
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color(0xFF53BDEB)
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { showMyQrDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                    ) {
                        Text("Done", color = Color.White)
                    }
                }
            )
        }
        
        if (showRosterDialog) {
            val totalMembers = 1 + uiState.connectedNodes.size + uiState.approvedSpectators.size
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showRosterDialog = false },
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Room Roster ($totalMembers)", fontWeight = FontWeight.Bold)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (uiState.isRoomSealed) Color(0xFFB71C1C).copy(alpha = 0.25f) else Color(0xFF25D366).copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, if (uiState.isRoomSealed) Color(0xFFFF5252) else WhatsAppGreen),
                            modifier = Modifier.clickable {
                                showRosterDialog = false
                                showRoomCapacityDialog = true
                            }
                        ) {
                            Text(
                                text = if (uiState.isRoomSealed) "🔒 SEALED" else "Cap: ${if (uiState.roomCapacityLimit > 0) uiState.roomCapacityLimit else "∞"}",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (uiState.isRoomSealed) Color(0xFFFF8A80) else WhatsAppGreen
                            )
                        }
                    }
                },
                text = {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Host
                        item {
                            ListItem(
                                headlineContent = { Text("${uiState.localUserName} (You)", fontWeight = FontWeight.Bold) },
                                supportingContent = { Text("${uiState.localUsernameId} • Host Phone 👑", color = WhatsAppGreen, style = MaterialTheme.typography.labelSmall) },
                                leadingContent = { Icon(Icons.Default.Person, contentDescription = null, tint = WhatsAppGreen) }
                            )
                        }

                        // App nodes
                        items(uiState.connectedNodes.filter { it.name.isNotBlank() }) { node ->
                            val displayName = uiState.knownUsers[node.id] ?: node.name
                            val handle = uiState.knownUserIds[node.id] ?: "@${node.name.lowercase().replace(" ", "")}"
                            ListItem(
                                headlineContent = { Text(displayName, fontWeight = FontWeight.SemiBold) },
                                supportingContent = { Text("$handle • Mesh App Node", color = Color(0xFF53BDEB), style = MaterialTheme.typography.labelSmall) },
                                leadingContent = {
                                    Box(
                                        modifier = Modifier.size(12.dp).background(Color(0xFF25D366), shape = androidx.compose.foundation.shape.CircleShape)
                                    )
                                },
                                trailingContent = {
                                    Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = {
                                            viewModel.setDmPeer(node.id)
                                            showRosterDialog = false
                                        }) {
                                            Icon(
                                                Icons.Default.Lock,
                                                contentDescription = "Direct Message",
                                                tint = Color(0xFF53BDEB)
                                            )
                                        }

                                        IconButton(onClick = {
                                            com.aetherweb.app.CallManager.initiateCall(node.id, displayName) { payload ->
                                                com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                                                com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                                            }
                                        }) {
                                            Icon(
                                                Icons.Default.Call,
                                                contentDescription = "Voice Call",
                                                tint = Color(0xFF25D366)
                                            )
                                        }

                                        if (uiState.isHotspotActive) {
                                            TextButton(onClick = {
                                                viewModel.kickParticipant(node.id, displayName)
                                                android.widget.Toast.makeText(context, "$displayName removed", android.widget.Toast.LENGTH_SHORT).show()
                                            }) {
                                                Text("Kick", color = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            )
                        }

                        // Web guests
                        items(uiState.approvedSpectators) { guestIp ->
                            ListItem(
                                headlineContent = { Text("Web Guest ($guestIp)", fontWeight = FontWeight.SemiBold) },
                                supportingContent = { Text("Browser WebChat Session 🌐", color = Color(0xFFFF9800), style = MaterialTheme.typography.labelSmall) },
                                leadingContent = { Icon(Icons.Default.Language, contentDescription = null, tint = Color(0xFFFF9800)) },
                                trailingContent = {
                                    if (uiState.isHotspotActive) {
                                        TextButton(onClick = {
                                            viewModel.kickParticipant(guestIp, "Web Guest $guestIp")
                                            android.widget.Toast.makeText(context, "Guest $guestIp removed", android.widget.Toast.LENGTH_SHORT).show()
                                        }) {
                                            Text("Kick", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            )
                        }
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            showRosterDialog = false
                            showRoomCapacityDialog = true
                        }) {
                            Text("Capacity Settings", color = WhatsAppGreen, fontWeight = FontWeight.Bold)
                        }
                        Button(onClick = { showRosterDialog = false }) { Text("Close") }
                    }
                }
            )
        }

        if (showPanicWipeConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showPanicWipeConfirmDialog = false },
                title = { Text("🚨 Emergency Panic Wipe", fontWeight = FontWeight.Bold, color = Color(0xFFEA4335)) },
                text = { Text("This will permanently destroy all local Room message history, call records, transferred media files, and cryptographic keys from this device with zero trace. This cannot be undone.") },
                confirmButton = {
                    Button(
                        onClick = {
                            showPanicWipeConfirmDialog = false
                            viewModel.emergencyPanicWipe(context)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEA4335))
                    ) {
                        Text("ERASE & PURGE ALL")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { showPanicWipeConfirmDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showNoPeersDialog) {
            AlertDialog(
                onDismissRequest = { showNoPeersDialog = false },
                title = { Text("No Nearby Peers Connected") },
                text = { Text("To make an HD WhatsApp voice call, connect another phone using the Share / Hotspot icon, or scan for nearby Wi-Fi Direct mesh nodes.") },
                confirmButton = {
                    Button(onClick = { showNoPeersDialog = false }) {
                        Text("Got It")
                    }
                }
            )
        }

        if (showCallPickerSheet) {
            AlertDialog(
                onDismissRequest = { showCallPickerSheet = false },
                title = { Text("Select Contact to Call", fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        uiState.connectedNodes.forEach { node ->
                            val displayName = uiState.knownUsers[node.id] ?: node.name
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showCallPickerSheet = false
                                        val peerIp = if (uiState.isHotspotActive) "192.168.49.1" else ""
                                        CallManager.initiateCall(node.id, displayName, peerIp) { payload ->
                                            com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                                            com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                                        }
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .background(Color(0xFF25D366).copy(alpha = 0.2f), androidx.compose.foundation.shape.CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(displayName.take(1).uppercase(), color = Color(0xFF25D366), fontWeight = FontWeight.Bold)
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(displayName, fontWeight = FontWeight.SemiBold)
                                    Text("Online via Wi-Fi Mesh", fontSize = 12.sp, color = Color(0xFF8696A0))
                                }
                                Icon(if (callPickerIsVideo) Icons.Default.Videocam else Icons.Default.Call, contentDescription = null, tint = Color(0xFF25D366))
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showCallPickerSheet = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        // Consolidated Call Chooser Dialog (Voice vs Video)
        if (showCallOptionDialog) {
            AlertDialog(
                onDismissRequest = { showCallOptionDialog = false },
                title = { Text("Start Mesh Call", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Select call mode with connected mesh peers:", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(4.dp))
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showCallOptionDialog = false
                                    if (uiState.connectedNodes.size == 1) {
                                        val peer = uiState.connectedNodes.first()
                                        val peerName = uiState.knownUsers[peer.id] ?: peer.name
                                        val peerIp = if (uiState.isHotspotActive) "192.168.49.1" else ""
                                        CallManager.initiateCall(peer.id, peerName, peerIp) { payload ->
                                            com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                                            com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                                        }
                                    } else {
                                        callPickerIsVideo = false
                                        showCallPickerSheet = true
                                    }
                                },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .background(WhatsAppGreen.copy(alpha = 0.2f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Call, contentDescription = null, tint = WhatsAppGreen)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("Voice Call", fontWeight = FontWeight.Bold)
                                    Text("Low-bandwidth encrypted Opus mesh audio", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showCallOptionDialog = false
                                    if (uiState.connectedNodes.size == 1) {
                                        val peer = uiState.connectedNodes.first()
                                        val peerName = uiState.knownUsers[peer.id] ?: peer.name
                                        val peerIp = if (uiState.isHotspotActive) "192.168.49.1" else ""
                                        CallManager.initiateCall(peer.id, peerName, peerIp) { payload ->
                                            com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                                            com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                                        }
                                    } else {
                                        callPickerIsVideo = true
                                        showCallPickerSheet = true
                                    }
                                },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .background(Color(0xFF53BDEB).copy(alpha = 0.2f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Videocam, contentDescription = null, tint = Color(0xFF53BDEB))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("Video Call", fontWeight = FontWeight.Bold)
                                    Text("P2P high-definition mesh video stream", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showCallOptionDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        // Room & Privacy Dialog (Burner Room, Clear History, Disconnect)
        if (showRoomPrivacyDialog) {
            AlertDialog(
                onDismissRequest = { showRoomPrivacyDialog = false },
                title = { Text("Room & Privacy Options", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showRoomPrivacyDialog = false
                                    viewModel.startBurnerRoom(300)
                                },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.LocalFireDepartment, contentDescription = null, tint = Color(0xFFFF9800))
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("Start Burner Room 🔥", fontWeight = FontWeight.Bold)
                                    Text("Self-destructs all messages after 5 minutes", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showRoomPrivacyDialog = false
                                    viewModel.clearChat()
                                },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = Color(0xFFE9EDEF))
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("Clear Chat History", fontWeight = FontWeight.Bold)
                                    Text("Remove all local messages from screen", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showRoomPrivacyDialog = false
                                    viewModel.disconnectAndCleanup()
                                },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.ExitToApp, contentDescription = null, tint = Color(0xFFEA4335))
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("Leave Room & Reset", fontWeight = FontWeight.Bold, color = Color(0xFFEA4335))
                                    Text("Disconnect from current mesh network", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showRoomPrivacyDialog = false }) {
                        Text("Close")
                    }
                }
            )
        }

        // Safety & SOS Dialog
        if (showSafetySosDialog) {
            AlertDialog(
                onDismissRequest = { showSafetySosDialog = false },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = Color(0xFFFF5252))
                        Spacer(Modifier.width(8.dp))
                        Text("Safety & Emergency SOS", fontWeight = FontWeight.Bold)
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showSafetySosDialog = false
                                    showSOSConfirmDialog = true
                                },
                            colors = CardDefaults.cardColors(
                                containerColor = if (uiState.isEmergencyMode) Color(0xFFFFEBEE) else MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFF5252))
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        if (uiState.isEmergencyMode) "Cancel Active SOS Beacon 🚨" else "Broadcast SOS Beacon 🚨",
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFFF5252)
                                    )
                                    Text("Sends emergency GPS beacon across all mesh hops", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.toggleEmergencySiren(context)
                                },
                            colors = CardDefaults.cardColors(
                                containerColor = if (uiState.isEmergencySirenActive) Color(0xFFFFEBEE) else MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = if (uiState.isEmergencySirenActive) Color.Red else Color.Gray)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        if (uiState.isEmergencySirenActive) "Stop Rescue Siren ⏹️" else "Start Rescue Siren 📢",
                                        fontWeight = FontWeight.Bold,
                                        color = if (uiState.isEmergencySirenActive) Color.Red else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text("Plays max-volume audio distress tone for search & rescue", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showSafetySosDialog = false
                                    showPanicWipeConfirmDialog = true
                                },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f))
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.DeleteForever, contentDescription = null, tint = Color(0xFFEA4335))
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("Emergency Panic Wipe 🗑️", fontWeight = FontWeight.Bold, color = Color(0xFFEA4335))
                                    Text("Zero-trace instant wipe of all keys and messages", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSafetySosDialog = false }) {
                        Text("Close")
                    }
                }
            )
        }

        // Contact Action Dialog when tapping a user header on any message
        if (selectedUser != null) {
            val userMsg = selectedUser!!
            val userHandle = uiState.knownUserIds[userMsg.senderId] ?: userMsg.senderHandle.ifBlank { "@${userMsg.senderName.lowercase().replace(" ", "")}" }
            AlertDialog(
                onDismissRequest = { selectedUser = null },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .background(WhatsAppOutgoingDark, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                userMsg.senderName.take(1).uppercase(),
                                color = WhatsAppGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(userMsg.senderName, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(userHandle, fontSize = 12.sp, color = Color(0xFF53BDEB))
                        }
                    }
                },
                text = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Mesh Peer ID: ${userMsg.senderId.take(12)}...",
                            style = MaterialTheme.typography.labelSmall,
                            color = WhatsAppSubtleText
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val peerId = userMsg.senderId
                                    selectedUser = null
                                    viewModel.setDmPeer(peerId)
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = "Direct Chat", tint = Color(0xFF53BDEB))
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Direct Chat (1-on-1 Mesh DM)", fontWeight = FontWeight.Medium)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val peerId = userMsg.senderId
                                    val name = userMsg.senderName
                                    selectedUser = null
                                    CallManager.initiateCall(peerId, name) { payload ->
                                        com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                                        com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                                    }
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Call, contentDescription = "Voice Call", tint = WhatsAppGreen)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Voice Call (Local HD Mesh Audio)", fontWeight = FontWeight.Medium)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val peerId = userMsg.senderId
                                    val name = userMsg.senderName
                                    selectedUser = null
                                    CallManager.initiateCall(peerId, name) { payload ->
                                        com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                                        com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                                    }
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Videocam, contentDescription = "Video Call", tint = WhatsAppGreen)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Video Call (Direct P2P Stream)", fontWeight = FontWeight.Medium)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { selectedUser = null }) {
                        Text("Close")
                    }
                }
            )
        }
        
        // --- Minimal Bitchat + LocalSend Connect & Share Screen ---
        if (showHotspotDialog) {
            ConnectAndShareDoor(
                uiState = uiState,
                viewModel = viewModel,
                context = context,
                initialMode = if (selectedQrTab == 1) 1 else 0,
                onDismiss = { showHotspotDialog = false },
                onOpenRoomSetup = { showRoomSetupDialog = true },
                onOpenDmWithPeer = { peerId, peerName ->
                    viewModel.startDmFromRadar(peerId, peerName)
                    currentTab = "Chat"
                }
            )
        }

        // --- Minimal Signal/Bitchat Settings Sheet ---
        if (showTransportsSheet) {
            TransportAndSecuritySheet(
                uiState = uiState,
                viewModel = viewModel,
                context = context,
                onDismiss = { showTransportsSheet = false },
                onOpenProfile = { showProfileDialog = true },
                onOpenRoomCapacity = { showRoomCapacityDialog = true },
                onOpenSafetySos = { showSafetySosDialog = true },
                onOpenImportBackup = { showImportBackupDialog = true },
                onOpenDiagnostics = { showDiagnosticsDialog = true }
            )
        }

        // --- Compact Top-Bar Internet / 5G PIN Bridge Popover ---
        if (showInternetBridgeDialog) {
            var bridgePinInput by remember(uiState.webSessionPin) {
                mutableStateOf(uiState.webSessionPin.ifBlank { "482910" })
            }
            AlertDialog(
                onDismissRequest = { showInternetBridgeDialog = false },
                containerColor = Color(0xFF131C21),
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Public,
                                contentDescription = null,
                                tint = if (uiState.isCloudBridgeEnabled) Color(0xFF38BDF8) else WhatsAppSubtleText,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                "Internet Bridge",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = Color.White
                            )
                        }
                        Switch(
                            checked = uiState.isCloudBridgeEnabled,
                            onCheckedChange = { enabled ->
                                viewModel.toggleCloudBridge(
                                    enabled = enabled,
                                    customPin = bridgePinInput.trim().ifBlank { "482910" }
                                )
                            },
                            modifier = Modifier.testTag("top_pill_bridge_switch")
                        )
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = bridgePinInput,
                                onValueChange = { bridgePinInput = it.filter { ch -> ch.isLetterOrDigit() }.take(10) },
                                singleLine = true,
                                label = { Text("6-Digit Room PIN") },
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    val pin = bridgePinInput.trim().ifBlank { "482910" }
                                    val cb = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    cb.setPrimaryClip(android.content.ClipData.newPlainText("PIN", pin))
                                    android.widget.Toast.makeText(context, "PIN $pin copied", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy PIN", tint = WhatsAppGreen)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val pin = bridgePinInput.trim().ifBlank { "482910" }
                                    viewModel.toggleCloudBridge(enabled = true, customPin = pin)
                                    android.widget.Toast.makeText(context, "Joined PIN $pin", android.widget.Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = Color(0xFF1F2C34),
                                    contentColor = Color(0xFF38BDF8)
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Join PIN", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            FilledTonalButton(
                                onClick = {
                                    val pin = bridgePinInput.trim().ifBlank { "482910" }
                                    viewModel.verifyCloudBridgeRoundTrip(pin)
                                    android.widget.Toast.makeText(context, "Testing...", android.widget.Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = Color(0xFF1F2C34),
                                    contentColor = WhatsAppGreen
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Test", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                        // Zero-Drain Host Data Guard summary inside Internet Bridge popover
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF0B141B),
                            border = BorderStroke(1.dp, Color(0xFF1F2C34)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "🛡️ Zero-Drain Data Guard",
                                        color = WhatsAppGreen,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "${dataGuardState.usedKb} KB / ${dataGuardState.budgetCapMb} MB",
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    text = "0 KB background OS leak on guests • Cap stops SIM spend automatically",
                                    color = WhatsAppSubtleText,
                                    fontSize = 11.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(5, 15, 50).forEach { cap ->
                                        val sel = dataGuardState.budgetCapMb == cap
                                        Surface(
                                            onClick = { CellularBridgeClient.setBudgetCapMb(cap) },
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (sel) WhatsAppGreen.copy(alpha = 0.2f) else Color(0xFF131C21),
                                            border = BorderStroke(1.dp, if (sel) WhatsAppGreen else Color(0xFF26353E)),
                                            modifier = Modifier.weight(1f).height(32.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    "${cap}MB",
                                                    color = if (sel) WhatsAppGreen else Color(0xFFD1D7DB),
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showInternetBridgeDialog = false }) {
                        Text("Done", color = WhatsAppGreen, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        // Full-Screen 10 kbps Voice + 25 KB Photo Visual Assist Studio Overlay
        if (showVisualAssistScreen) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { showVisualAssistScreen = false },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = false
                )
            ) {
                VisualAssistScreen(
                    uiState = uiState,
                    initialPeerName = visualAssistPeerName,
                    onClose = { showVisualAssistScreen = false }
                )
            }
        }

        // Full-Screen Offline & Long-Distance WebRTC HD Video Room Overlay
        if (showWebRtcVideoScreen) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = {
                    IntercomEngine.cancelOutgoingCall()
                    showWebRtcVideoScreen = false
                },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = false
                )
            ) {
                WebRtcVideoCallScreen(
                    uiState = uiState,
                    initialRoomName = webRtcRoomSlug,
                    initialRemoteMode = webRtcRemoteMode,
                    explicitHostIp = webRtcExplicitHostIp,
                    audioOnly = webRtcAudioOnly,
                    onClose = {
                        IntercomEngine.cancelOutgoingCall()
                        showWebRtcVideoScreen = false
                    }
                )
            }
        }

        // Full-Screen 1-Tap Incoming Room Call Overlay (Video / Voice)
        val incomingRoomCall = intercomState.incomingCall
        if (incomingRoomCall != null) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { IntercomEngine.declineIncomingCall(context) },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false
                )
            ) {
                IncomingRoomRingOverlay(
                    call = incomingRoomCall,
                    onAccept = {
                        val accepted = IntercomEngine.acceptIncomingCall(context)
                        if (accepted != null) {
                            webRtcRemoteMode = false
                            webRtcRoomSlug = accepted.roomSlug
                            webRtcExplicitHostIp = accepted.hostIp
                            webRtcAudioOnly = !accepted.isVideo
                            showWebRtcVideoScreen = true
                        }
                    },
                    onDecline = {
                        IntercomEngine.declineIncomingCall(context)
                    }
                )
            }
        }

        // 15-Second First-Launch Family & Building Setup Sheet
        if (showFamilyOnboarding) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { showFamilyOnboarding = false },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = false
                )
            ) {
                FamilySetupOnboardingSheet(
                    initialRoomLabel = intercomState.roomLabel,
                    initialScenario = familyHubState.selectedScenario,
                    initialHubEnabled = familyHubState.isHubModeEnabled,
                    onCompleted = { scenario ->
                        showFamilyOnboarding = false
                        if (scenario == "home" || scenario == "hotel") {
                            currentTab = "Calls"
                        }
                    },
                    onDismiss = {
                        FamilyHubManager.completeOnboarding(
                            context = context,
                            scenario = familyHubState.selectedScenario,
                            roomLabel = intercomState.roomLabel,
                            enableHub = familyHubState.isHubModeEnabled
                        )
                        showFamilyOnboarding = false
                    }
                )
            }
        }

        if (showUnifiedConnectSheet) {
            AlertDialog(
                onDismissRequest = { showUnifiedConnectSheet = false },
                containerColor = Color(0xFF131C21),
                title = {
                    Text("Connect Device", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // Choice 1: Nearby Phone (Offline Wi-Fi + BLE Mesh)
                        Surface(
                            onClick = {
                                showUnifiedConnectSheet = false
                                selectedQrTab = 0
                                if (!uiState.isHotspotActive && uiState.discoveredHostSsid != null && !uiState.isWifiConnected) {
                                    viewModel.connectToDiscoveredHotspot()
                                } else {
                                    showHotspotDialog = true
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF0F2E22),
                            border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.WifiTethering, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(24.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        if (uiState.discoveredHostSsid != null && !uiState.isHotspotActive)
                                            "Join Nearby: ${uiState.discoveredHostSsid}"
                                        else if (uiState.isHotspotActive)
                                            "Manage Offline Room (${uiState.hotspotSsid})"
                                        else
                                            "Nearby Phone (Offline Wi-Fi + BLE)",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.5.sp
                                    )
                                    Text(
                                        "Auto-shares Wi-Fi password over BLE with nearby phones",
                                        color = WhatsAppSubtleText,
                                        fontSize = 11.5.sp
                                    )
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = WhatsAppGreen)
                            }
                        }

                        // Choice 2: Laptop / PC Browser
                        Surface(
                            onClick = {
                                showUnifiedConnectSheet = false
                                selectedQrTab = 1
                                showHotspotDialog = true
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF1A252C),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.LaptopMac, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(24.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Laptop / PC Browser", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                    Text("Send AirChat-Drop.html or open http://${uiState.hotspotIp.ifBlank { "192.168.43.1" }}:8080", color = WhatsAppSubtleText, fontSize = 11.5.sp)
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color(0xFF38BDF8))
                            }
                        }

                        // Choice 3: Remote Device (6-Digit PIN Cloud Bridge)
                        Surface(
                            onClick = {
                                showUnifiedConnectSheet = false
                                showInternetBridgeDialog = true
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF1A252C),
                            border = BorderStroke(1.dp, Color(0xFFB388FF).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.Public, contentDescription = null, tint = Color(0xFFB388FF), modifier = Modifier.size(24.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Remote Device (6-Digit PIN)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                    Text("Sync chat & files across any Wi-Fi or 5G network", color = WhatsAppSubtleText, fontSize = 11.5.sp)
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color(0xFFB388FF))
                            }
                        }

                        // Choice 4: Share AirChat APK Offline (0 MB Mobile Data — Solves BitChat's Download Problem)
                        Surface(
                            onClick = {
                                showUnifiedConnectSheet = false
                                try {
                                    val srcApk = java.io.File(context.applicationInfo.sourceDir)
                                    val cachedApk = java.io.File(context.cacheDir, "AirChat.apk")
                                    srcApk.copyTo(cachedApk, overwrite = true)
                                    val apkUri = androidx.core.content.FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        cachedApk
                                    )
                                    val hostIp = uiState.hotspotIp.ifBlank { com.aetherweb.app.NetworkUtils.getLocalIpAddress() }
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/vnd.android.package-archive"
                                        putExtra(Intent.EXTRA_STREAM, apkUri)
                                        putExtra(
                                            Intent.EXTRA_TEXT,
                                            "Install AirChat offline (0 MB data) or download from http://$hostIp:8080/apk"
                                        )
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share AirChat.apk Offline"))
                                } catch (e: Exception) {
                                    val hostIp = uiState.hotspotIp.ifBlank { "192.168.43.1" }
                                    android.widget.Toast.makeText(
                                        context,
                                        "Friend can download APK at http://$hostIp:8080/apk",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF1A252C),
                            border = BorderStroke(1.dp, Color(0xFFFFB74D).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.InstallMobile, contentDescription = null, tint = Color(0xFFFFB74D), modifier = Modifier.size(24.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Share AirChat APK Offline (0 MB Data)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                    Text("Send APK via Quick Share/Bluetooth or http://${uiState.hotspotIp.ifBlank { "192.168.43.1" }}:8080/apk", color = WhatsAppSubtleText, fontSize = 11.5.sp)
                                }
                                Icon(Icons.Default.Share, contentDescription = null, tint = Color(0xFFFFB74D), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showUnifiedConnectSheet = false }) {
                        Text("Close", color = WhatsAppSubtleText)
                    }
                }
            )
        }

        // QR Code Dialog for individual hosted file
        if (selectedFileForQr != null) {
            val file = selectedFileForQr!!
            val fileDownloadUrl = "http://${if (uiState.hotspotIp.isNotBlank()) uiState.hotspotIp else com.aetherweb.app.NetworkUtils.getLocalIpAddress()}:8080/files/${android.net.Uri.encode(file.name)}"
            AlertDialog(
                onDismissRequest = { selectedFileForQr = null },
                title = { Text(file.name, maxLines = 1, fontWeight = FontWeight.Bold) },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text("Scan to download this file directly via offline CDN:", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(12.dp))
                        com.aetherweb.app.QRCodeImage(
                            content = fileDownloadUrl,
                            modifier = Modifier.size(200.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(fileDownloadUrl, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    }
                },
                confirmButton = {
                    Button(onClick = { selectedFileForQr = null }) { Text("Close") }
                }
            )
        }

        // Import Backup JSON Dialog
        if (showImportBackupDialog) {
            AlertDialog(
                onDismissRequest = { showImportBackupDialog = false },
                title = { Text("Import Chat Backup") },
                text = {
                    Column {
                        Text("Paste backup JSON content to restore messages:", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = importBackupJsonText,
                            onValueChange = { importBackupJsonText = it },
                            placeholder = { Text("Paste JSON here...") },
                            modifier = Modifier.fillMaxWidth().height(140.dp)
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (importBackupJsonText.isNotBlank()) {
                                viewModel.importChatBackup(context, importBackupJsonText)
                                importBackupJsonText = ""
                                showImportBackupDialog = false
                            }
                        },
                        enabled = importBackupJsonText.isNotBlank()
                    ) {
                        Text("Restore")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showImportBackupDialog = false }) { Text("Cancel") }
                }
            )
        }

        if (showDiagnosticsDialog) {
            AlertDialog(
                onDismissRequest = { showDiagnosticsDialog = false },
                title = { Text("Diagnostic Logs") },
                text = {
                    val logs = com.aetherweb.app.DiagnosticLogger.events.collectAsState().value
                    androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.heightIn(max = 400.dp).fillMaxWidth()) {
                        items(count = logs.size) { i ->
                            val log = logs[i]
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                Text("[${log.timestamp}] ${log.component} - ${log.action}", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text(log.detail, fontSize = 12.sp)
                                HorizontalDivider()
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showDiagnosticsDialog = false }) { Text("Close") } }
            )
        }

        if (showSOSConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showSOSConfirmDialog = false },
                icon = {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = "SOS Warning",
                        tint = Color(0xFFFF5252),
                        modifier = Modifier.size(36.dp)
                    )
                },
                title = {
                    Text(
                        if (uiState.isEmergencyMode) "Active SOS Beacon" else "Broadcast SOS Beacon",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column {
                        if (uiState.isEmergencyMode) {
                            Text(
                                "Your Emergency Beacon is currently broadcasting coordinates and distress signal to all nearby mesh peers.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        } else {
                            Text(
                                "This sends an immediate high-priority distress broadcast with your peer ID and coordinates to all discovered Wi-Fi & BLE mesh nodes in range.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            androidx.compose.material3.OutlinedTextField(
                                value = sosCustomReasonInput,
                                onValueChange = { sosCustomReasonInput = it },
                                label = { Text("Emergency Note (optional)") },
                                placeholder = { Text("e.g. Need medical assistance / lost") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                confirmButton = {
                    if (uiState.isEmergencyMode) {
                        Button(
                            onClick = {
                                viewModel.cancelSOS()
                                showSOSConfirmDialog = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                        ) {
                            Text("Cancel / Stand Down", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = {
                                val reason = if (sosCustomReasonInput.isNotBlank()) sosCustomReasonInput.trim() else "Immediate Assistance Required!"
                                viewModel.triggerSOS(customMessage = reason)
                                showSOSConfirmDialog = false
                                sosCustomReasonInput = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                        ) {
                            Text("BROADCAST SOS", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSOSConfirmDialog = false }) {
                        Text("Dismiss")
                    }
                }
            )
        }
    }
}

@Composable
fun ChatTab(
    uiState: MeshState,
    viewModel: MeshViewModel,
    onUserClick: (ChatMessage) -> Unit,
    onNavigateToFeed: () -> Unit = {},
    onOpenConnectDoor: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var fullScreenImageUrl by remember { mutableStateOf<String?>(null) }
    var activeToolToRun by remember { mutableStateOf<ActiveToolInfo?>(null) }
    
    var isRecording by remember { mutableStateOf(false) }
    val audioRecorder = remember { com.aetherweb.app.AudioRecorderHelper(context) }
    
    val recordPermissionLauncher = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { isGranted ->
        if (isGranted) {
            isRecording = true
            audioRecorder.startRecording()
        } else {
            android.widget.Toast.makeText(context, "Microphone permission required", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    
    var privateRoomInput by remember { mutableStateOf("") }
    
    val photoPicker = rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let { viewModel.shareFile(it) }
    }

    if (fullScreenImageUrl != null) {
        val currentImageUrl = fullScreenImageUrl!!
        val localFile = remember(currentImageUrl) { com.aetherweb.app.MeshStorageManager.findLocalFile(context, currentImageUrl) }
        val displayModel: Any = localFile ?: currentImageUrl
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { fullScreenImageUrl = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                coil.compose.AsyncImage(
                    model = displayModel,
                    contentDescription = "Full Screen Image",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )
                // Top control bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { fullScreenImageUrl = null }) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = currentImageUrl.substringAfterLast("/").ifEmpty { "Mesh Photo" },
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            viewModel.saveImageToGallery(context, currentImageUrl)
                        }
                    ) {
                        Icon(Icons.Default.Download, contentDescription = "Save to Gallery", tint = WhatsAppGreen)
                    }
                }
            }
        }
    }

    if (activeToolToRun != null) {
        val tool = activeToolToRun!!
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { activeToolToRun = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color(0xFF0F172A)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1E293B))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("⚡", fontSize = 18.sp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(tool.title, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8), fontSize = 15.sp)
                                Text("Interactive Tool (${tool.lang})", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                        }
                        IconButton(onClick = { activeToolToRun = null }) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                        }
                    }
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { ctx ->
                            android.webkit.WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                webViewClient = android.webkit.WebViewClient()
                                if (tool.lang.equals("HTML", ignoreCase = true)) {
                                    loadDataWithBaseURL("http://127.0.0.1/", tool.code, "text/html", "UTF-8", null)
                                } else {
                                    val consoleHtml = """
                                        <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1.0"><style>body{background:#0f172a;color:#f8fafc;font-family:monospace;padding:16px;}#log{background:#1e293b;padding:14px;border-radius:10px;white-space:pre-wrap;color:#38bdf8;border:1px solid #334155;}</style></head><body><h3>⚡ ${tool.title}</h3><div id="log">Running script...&#10;</div><script>const el=document.getElementById('log');console.log=(m)=>{el.innerText+=m+'\n';};try{${tool.code};console.log('\n✨ Execution completed.');}catch(e){console.log('\n❌ Error: '+e.message);}</script></body></html>
                                    """.trimIndent()
                                    loadDataWithBaseURL("http://127.0.0.1/", consoleHtml, "text/html", "UTF-8", null)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    var activeGatewayDialogType by remember { mutableStateOf<String?>(null) }
    var gatewayQueryInput by remember { mutableStateOf("") }
    var selectedTranslateLang by remember { mutableStateOf("hindi") }

    if (activeGatewayDialogType != null) {
        val currentMode = activeGatewayDialogType ?: "ask"
        val presets: List<Pair<String, String>> = when (currentMode) {
            "ask" -> listOf(
                "💻 Binary Search Kotlin" to "Write a compact binary search function in Kotlin",
                "🩺 Heat Stroke First Aid" to "First aid steps for heat stroke and dehydration",
                "📡 BLE GATT vs L2CAP" to "Explain difference between BLE GATT and L2CAP in simple terms",
                "⚡ 5 SQL Interview Qs" to "Top 5 SQL interview questions with short answers"
            )
            "tr" -> listOf(
                "🇮🇳 To Hindi" to "Where is the nearest railway station and hospital?",
                "🇮🇳 To Tamil" to "Welcome to our college tech fest",
                "🇯🇵 To Japanese" to "Thank you very much for your help",
                "🇪🇸 To Spanish" to "We are connected over offline mesh Wi-Fi"
            )
            "weather" -> listOf(
                "📍 My Location" to "",
                "Mumbai" to "Mumbai",
                "New Delhi" to "New Delhi",
                "Bengaluru" to "Bengaluru",
                "Tokyo" to "Tokyo",
                "London" to "London"
            )
            else -> listOf(
                "ISRO" to "ISRO",
                "Chandrayaan-3" to "Chandrayaan-3",
                "Albert Einstein" to "Albert Einstein",
                "Bitcoin" to "Bitcoin",
                "Quantum computing" to "Quantum computing"
            )
        }

        AlertDialog(
            onDismissRequest = { activeGatewayDialogType = null },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "⚡ Smart Cellular Mesh Gateway",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    // 4-Mode Switcher Row inside the single modal (Zero UI clutter)
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val modes = listOf(
                            "ask" to "🧠 Ask AI",
                            "tr" to "🌐 Translate",
                            "weather" to "🌦️ Weather",
                            "wiki" to "📚 Wiki"
                        )
                        items(modes.size) { i ->
                            val (modeKey, modeLabel) = modes[i]
                            FilterChip(
                                selected = currentMode == modeKey,
                                onClick = {
                                    activeGatewayDialogType = modeKey
                                    gatewayQueryInput = ""
                                },
                                label = { Text(modeLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            )
                        }
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        when (currentMode) {
                            "ask" -> "Ask any coding, study, medical first-aid, or general question via the Host's cellular connection (or auto-queue in dead-zones):"
                            "tr" -> "Translate any sentence into Hindi, English, Tamil, Telugu, Spanish, Japanese, etc.:"
                            "weather" -> "Real-time Open-Meteo satellite weather for any city in the world:"
                            else -> "Live Wikipedia article summary with revision timestamp and source URL:"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (currentMode == "tr") {
                        val langs = listOf("hindi", "english", "tamil", "telugu", "marathi", "bengali", "spanish", "japanese", "french")
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(langs.size) { idx ->
                                val lang = langs[idx]
                                FilterChip(
                                    selected = selectedTranslateLang == lang,
                                    onClick = { selectedTranslateLang = lang },
                                    label = { Text(lang.replaceFirstChar { it.uppercase() }, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = gatewayQueryInput,
                        onValueChange = { gatewayQueryInput = it },
                        label = {
                            Text(
                                when (currentMode) {
                                    "ask" -> "Ask anything (e.g. code, science, first-aid)"
                                    "tr" -> "Text to translate into ${selectedTranslateLang.replaceFirstChar { it.uppercase() }}"
                                    "weather" -> "City Name (or leave blank for auto-location)"
                                    else -> "Enter any Wikipedia topic"
                                }
                            )
                        },
                        placeholder = {
                            Text(
                                when (currentMode) {
                                    "ask" -> "e.g. Write binary search in Kotlin..."
                                    "tr" -> "e.g. Where is the nearest hospital?"
                                    "weather" -> "e.g. Mumbai, Pune, New York, Tokyo..."
                                    else -> "e.g. Ratan Tata, Mars, Python..."
                                }
                            )
                        },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Quick Try:", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(presets.size) { idx ->
                            val (label, value) = presets[idx]
                            AssistChip(
                                onClick = {
                                    val cmd = when (currentMode) {
                                        "ask" -> "/ask $value"
                                        "tr" -> {
                                            val lang = when {
                                                label.contains("Tamil", ignoreCase = true) -> "tamil"
                                                label.contains("Japanese", ignoreCase = true) -> "japanese"
                                                label.contains("Spanish", ignoreCase = true) -> "spanish"
                                                else -> selectedTranslateLang
                                            }
                                            "/tr $lang $value"
                                        }
                                        "weather" -> if (value.isBlank()) "/weather" else "/weather $value"
                                        else -> "/wiki $value"
                                    }
                                    viewModel.sendMessage(cmd)
                                    activeGatewayDialogType = null
                                    gatewayQueryInput = ""
                                },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val q = gatewayQueryInput.trim()
                        val cmd = when (currentMode) {
                            "ask" -> "/ask ${q.ifEmpty { "Explain how offline mesh networks work in 3 bullet points" }}"
                            "tr" -> "/tr $selectedTranslateLang ${q.ifEmpty { "Hello friend, how are you?" }}"
                            "weather" -> if (q.isEmpty()) "/weather" else "/weather $q"
                            else -> "/wiki ${q.ifEmpty { "India" }}"
                        }
                        viewModel.sendMessage(cmd)
                        activeGatewayDialogType = null
                        gatewayQueryInput = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                ) {
                    Text(
                        when (currentMode) {
                            "ask" -> "Ask Smart Gateway"
                            "tr" -> "Translate Now"
                            "weather" -> "Fetch Weather"
                            else -> "Search Wiki"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { activeGatewayDialogType = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WhatsAppChatBackgroundDark)
    ) {
        // Keep active conversation marked as read so unread badge stays accurate
        val myLocalNodeId = com.aetherweb.app.MeshNetworkManager.localNodeId
        LaunchedEffect(uiState.messages.size, uiState.activeDmPeerId) {
            viewModel.markConversationRead(uiState.activeDmPeerId ?: "#mesh")
        }

        // --- Briar-Style Conversation Switcher Pill Strip (Public #mesh + Saved Contacts + Unread Badges) ---
        val contactEntries = remember(uiState.knownUsers, uiState.connectedNodes, myLocalNodeId) {
            val connectedIds = uiState.connectedNodes.map { it.id }.toSet()
            uiState.knownUsers.entries
                .filter { it.key != myLocalNodeId && it.key != "SYSTEM" && it.key.isNotBlank() }
                .sortedWith(compareByDescending<Map.Entry<String, String>> { it.key in connectedIds }.thenBy { it.value.lowercase() })
        }

        if (contactEntries.isNotEmpty() || uiState.activeDmPeerId != null) {
            val meshLastRead = uiState.lastReadTimestamps["#mesh"] ?: 0L
            val meshUnread = if (uiState.activeDmPeerId == null) 0 else uiState.messages.count {
                it.recipientId == null && it.senderId != myLocalNodeId && it.senderId != "SYSTEM" && it.timestamp > meshLastRead
            }

            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF111B21))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "conv_mesh") {
                    val isSelected = uiState.activeDmPeerId == null
                    Surface(
                        onClick = { viewModel.clearDmPeer() },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) Color(0xFF005C4B) else Color(0xFF1F2C34),
                        border = BorderStroke(1.dp, if (isSelected) WhatsAppGreen else Color(0xFF2A3942)),
                        modifier = Modifier.testTag("conv_pill_mesh")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "📡 #mesh",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) Color.White else Color(0xFFD1D7DB)
                            )
                            if (meshUnread > 0) {
                                Surface(color = WhatsAppGreen, shape = CircleShape) {
                                    Text(
                                        text = if (meshUnread > 99) "99+" else meshUnread.toString(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.Black,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                items(contactEntries.size, key = { idx -> "conv_${contactEntries[idx].key}" }) { idx ->
                    val (peerId, peerName) = contactEntries[idx]
                    val isSelected = uiState.activeDmPeerId == peerId
                    val isOnline = uiState.connectedNodes.any { it.id == peerId } ||
                        (peerId.startsWith("web_") && uiState.approvedSpectators.contains(peerId.removePrefix("web_")))
                    val peerLastRead = uiState.lastReadTimestamps[peerId] ?: 0L
                    val unreadCount = if (isSelected) 0 else uiState.messages.count {
                        it.senderId == peerId && it.recipientId == myLocalNodeId && it.timestamp > peerLastRead
                    }

                    Surface(
                        onClick = { viewModel.startDmFromRadar(peerId, peerName) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) Color(0xFF0C4A6E) else Color(0xFF1F2C34),
                        border = BorderStroke(1.dp, if (isSelected) WhatsAppCheckmarkBlue else Color(0xFF2A3942))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isOnline) WhatsAppGreen else Color(0xFF64748B))
                            )
                            Text(
                                text = peerName,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected || unreadCount > 0) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color.White else Color(0xFFD1D7DB),
                                maxLines = 1
                            )
                            if (unreadCount > 0) {
                                Surface(color = WhatsAppGreen, shape = CircleShape) {
                                    Text(
                                        text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.Black,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // --- Pinned Hotspot Banner (only show when top Hotspot Credential Bar isn't already showing the same SSID) ---
        if (uiState.pinnedHotspot != null && !(uiState.isHotspotActive && uiState.hotspotSsid == uiState.pinnedHotspot?.ssid)) {
            val pinned = uiState.pinnedHotspot!!
            val context = androidx.compose.ui.platform.LocalContext.current
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)),
                shape = RoundedCornerShape(14.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("📌", fontSize = 16.sp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "PINNED: Mesh Hotspot & Web Portal",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        IconButton(
                            onClick = { viewModel.unpinHotspot() },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Unpin", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f))
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "• Network: ${pinned.ssid}\n• Password: ${if (pinned.password.isNotBlank() && pinned.password != "PRIVATE") pinned.password else "[Private Room]"}\n• Web: http://${pinned.ip}:8080",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                val fullText = "Wi-Fi Network: ${pinned.ssid}\nPassword: ${pinned.password}\nWeb Portal: http://${pinned.ip}:8080"
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Hotspot Info", fullText))
                                android.widget.Toast.makeText(context, "Copied Hotspot details!", android.widget.Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy Info", fontSize = 12.sp)
                        }

                        if (!uiState.isHotspotActive && !uiState.isWifiConnected) {
                            Button(
                                onClick = {
                                    viewModel.connectToDiscoveredHotspot(passwordOverride = if (pinned.password != "PRIVATE") pinned.password else null)
                                    android.widget.Toast.makeText(context, "Connecting to ${pinned.ssid}...", android.widget.Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Connect", fontSize = 12.sp)
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    val portalIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("http://${pinned.ip}:8080"))
                                    try {
                                        context.startActivity(portalIntent)
                                    } catch (e: Exception) {
                                        android.widget.Toast.makeText(context, "Cannot open browser", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text("Open Web", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        val showHotspotConnect = uiState.discoveredHostSsid != null && !uiState.isHotspotActive && !uiState.isWifiConnected
        val show5GProximityJoin = uiState.discoveredRoomPin != null && !uiState.isCloudBridgeEnabled
        if (showHotspotConnect || show5GProximityJoin) {
            val context = androidx.compose.ui.platform.LocalContext.current
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Wifi, contentDescription = "Proximity Room Found")
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (showHotspotConnect && show5GProximityJoin) "Nearby AirChat Peer Found (5G + Offline Wi-Fi)"
                            else if (show5GProximityJoin) "Nearby AirChat Peer Found (30m BLE Radar)"
                            else "High-Speed Mesh Found!",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Option A: 0.2s Instant 5G Proximity Room Join (Zero Hotspot Needed — Keep Current Wi-Fi/5G On)
                    if (show5GProximityJoin) {
                        Text(
                            text = "⚡ Instant 5G Proximity Room (PIN: ${uiState.discoveredRoomPin}) — Join in 0.2s without turning off your Wi-Fi or 5G!",
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Button(
                            onClick = {
                                viewModel.joinDiscovered5GRoom()
                                android.widget.Toast.makeText(
                                    context,
                                    "⚡ Joined Room ${uiState.discoveredRoomPin} via 5G Bridge!",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                            modifier = Modifier.padding(top = 8.dp).fillMaxWidth()
                        ) {
                            Text("⚡ Join via 5G Now (Keep My Wi-Fi On)", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Option B: Offline Local Wi-Fi Hotspot Auto-Connect (Zero Internet Needed)
                    if (showHotspotConnect) {
                        if (uiState.discoveredHostPwd == "PRIVATE") {
                            Text("Host: ${uiState.discoveredHostSsid}\nPassword: [Private Room]", modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
                            androidx.compose.material3.OutlinedTextField(
                                value = privateRoomInput,
                                onValueChange = { privateRoomInput = it },
                                label = { Text("Enter Room Password") },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            )
                            Row(modifier = Modifier.padding(top = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (privateRoomInput.isNotBlank()) {
                                            viewModel.connectToDiscoveredHotspot(passwordOverride = privateRoomInput)
                                            android.widget.Toast.makeText(context, "Requesting connection...", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    enabled = privateRoomInput.isNotBlank()
                                ) {
                                    Text("Connect Local Wi-Fi")
                                }
                            }
                        } else {
                            Text(
                                "Offline Hotspot: ${uiState.discoveredHostSsid} (IP: ${uiState.discoveredHostIp ?: "Auto"})",
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                            Row(modifier = Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    viewModel.connectToDiscoveredHotspot()
                                    android.widget.Toast.makeText(context, "Requesting local Wi-Fi connection...", android.widget.Toast.LENGTH_SHORT).show()
                                }, modifier = Modifier.weight(1f)) {
                                    Text("📶 Offline Wi-Fi")
                                }
                                
                                OutlinedButton(onClick = {
                                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    val clip = android.content.ClipData.newPlainText("Wi-Fi Password", uiState.discoveredHostPwd)
                                    clipboard.setPrimaryClip(clip)
                                    android.widget.Toast.makeText(context, "Password copied! Select ${uiState.discoveredHostSsid} in settings.", android.widget.Toast.LENGTH_LONG).show()
                                    
                                    val intent = android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
                                    context.startActivity(intent)
                                }, modifier = Modifier.weight(1f)) {
                                    Text("Copy Password")
                                }
                            }
                        }
                    }
                }
            }
        }
        
        if (uiState.hotspotError != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.padding(16.dp).fillMaxWidth()
            ) {
                Text(uiState.hotspotError, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(16.dp))
            }
        }
        
        // Emergency SOS Broadcast Beacon Alert Banner
        if (uiState.activeSOSAlert != null) {
            val alert = uiState.activeSOSAlert!!
            Card(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFB71C1C))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = "Emergency Alert",
                                tint = Color.Yellow,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                "🚨 EMERGENCY SOS BEACON",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp
                            )
                        }
                        IconButton(
                            onClick = { viewModel.dismissSOSAlert() },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss Alert", tint = Color.White)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "From: ${alert.senderName} (${alert.senderHandle.ifBlank { "@peer" }})",
                        color = Color.Yellow,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Text(
                        alert.message,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    if (alert.lat != null && alert.lng != null) {
                        Text(
                            "📍 Location: %.5f, %.5f".format(alert.lat, alert.lng),
                            color = Color(0xFFFFD54F),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                viewModel.setDmPeer(alert.senderId)
                            }
                        ) {
                            Text("Direct Reply", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                CallManager.initiateCall(alert.senderId, alert.senderName) { payload ->
                                    com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                                    com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFFB71C1C))
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Call Node", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Active 1-on-1 DM Top Header Pill
        if (uiState.activeDmPeerId != null) {
            val dmPeerId = uiState.activeDmPeerId!!
            val peerName = uiState.knownUsers[dmPeerId] ?: "Peer_${dmPeerId.take(5)}"
            val peerHandle = uiState.knownUserIds[dmPeerId] ?: "@${peerName.lowercase().replace(" ", "")}"

            Surface(
                color = Color(0xFF102A38),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = WhatsAppCheckmarkBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                "Direct Chat with $peerName",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                "$peerHandle • Only visible to both of you",
                                color = WhatsAppCheckmarkBlue,
                                fontSize = 11.sp
                            )
                        }
                    }
                    TextButton(onClick = { viewModel.clearDmPeer() }) {
                        Text("Exit DM", color = Color(0xFFE9EDEF), fontSize = 12.sp)
                    }
                }
            }
        }

        // Active SOS Beacon Local Sender Banner
        if (uiState.isEmergencyMode) {
            Card(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFD32F2F))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = Color.Yellow)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Broadcasting Emergency SOS Beacon", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("Pinging all nearby mesh nodes", color = Color(0xFFFFCDD2), fontSize = 11.sp)
                        }
                    }
                    Button(
                        onClick = { viewModel.cancelSOS() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Red)
                    ) {
                        Text("Cancel SOS", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }


        
        // Burner Room Banner
        if (uiState.isBurnerRoomActive) {
            Card(
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = "Burner Room", tint = MaterialTheme.colorScheme.onErrorContainer)
                            Spacer(modifier = Modifier.width(16.dp))
                            Text("🔥 BURNER ROOM ACTIVE", color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.Bold)
                        }
                        Text("${uiState.burnerRoomCountdown}s", color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Participants: ${uiState.activeBurnerKeys.joinToString(", ")}", color = MaterialTheme.colorScheme.onErrorContainer, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = { viewModel.leaveBurnerRoom() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
                        Text("LEAVE & DESTROY")
                    }
                }
            }
        }
        
    val chatListState = rememberLazyListState()

        // WhatsApp-style Pinned Message Banner
        val pinnedMsg = remember(uiState.pinnedMessageId, uiState.messages) {
            uiState.messages.find { it.id == uiState.pinnedMessageId }
        }
        if (pinnedMsg != null) {
            Surface(
                color = Color(0xFF1F2C34),
                shape = RoundedCornerShape(10.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF25D366).copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable {
                        coroutineScope.launch {
                            chatListState.animateScrollToItem(0)
                        }
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = "Pinned",
                            tint = Color(0xFF25D366),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Pinned: ${pinnedMsg.senderName}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF25D366)
                            )
                            Text(
                                text = pinnedMsg.message,
                                fontSize = 12.sp,
                                color = Color(0xFFE9EDEF),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = { viewModel.togglePinMessage(pinnedMsg.id) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Unpin",
                            tint = Color(0xFF8696A0),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        LazyColumn(
            state = chatListState,
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
            reverseLayout = true
        ) {
            if (uiState.activePoll != null) {
                item {
                    com.aetherweb.app.ui.screens.PollOverlay(
                        poll = uiState.activePoll!!,
                        onVote = { viewModel.votePoll(uiState.activePoll!!.id, it) },
                        onClose = { viewModel.closePoll() }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
            val chronList = if (uiState.activeDmPeerId != null) {
                val peerId = uiState.activeDmPeerId!!
                val peerName = uiState.knownUsers[peerId] ?: peerId
                val myId = com.aetherweb.app.MeshNetworkManager.localNodeId
                uiState.messages.filter { msg ->
                    val isWebDmMatch = (peerId.startsWith("web_") || peerId == "web_client") &&
                        (msg.senderId == "web_client" || msg.senderId == peerId || msg.senderName.equals(peerName, ignoreCase = true))
                    // Show in DM thread if it's an exchange between me and peer
                    ((msg.senderId == peerId || isWebDmMatch) && (msg.recipientId == myId || msg.recipientId == null)) ||
                    (msg.isFromMe && msg.recipientId == peerId)
                }
            } else {
                // Public room: show broadcast messages (messages without a private recipient or system messages)
                uiState.messages.filter { msg ->
                    msg.recipientId == null || msg.isEmergency
                }
            }
            if (chronList.isNotEmpty()) {
                item {
                    val pillLabel = if (uiState.activeDmPeerId != null) "🔒 Private 1-on-1 Direct Chat" else "🔒 End-to-End Encrypted Mesh • Zero Cloud"
                    WhatsAppDatePill(pillLabel)
                    Spacer(modifier = Modifier.height(10.dp))
                }
            } else {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF1F2C34),
                            modifier = Modifier.size(52.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Security,
                                    contentDescription = null,
                                    tint = WhatsAppGreen,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                        Text(
                            text = if (uiState.activeDmPeerId != null) "Private 1-on-1 Chat" else "Welcome to AirChat #mesh",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFE9EDEF),
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (uiState.activeDmPeerId != null) "End-to-end encrypted direct session" else "Zero-Install Laptop Dock • BLE/Wi-Fi Mesh • 1-Bar AI & Wiki",
                            style = MaterialTheme.typography.labelSmall,
                            color = WhatsAppSubtleText
                        )

                        if (uiState.activeDmPeerId == null) {
                            Spacer(Modifier.height(4.dp))

                            // Action Card 1: Connect My Laptop (Zero-QR Dock)
                            Surface(
                                onClick = { onOpenConnectDoor(0) },
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF131C21),
                                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().testTag("quickstart_connect_laptop")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFF38BDF8).copy(alpha = 0.16f),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.LaptopMac, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(20.dp))
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("💻 Connect Laptop (Zero-QR Dock)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                        Text("Instant File Cards & 2-Way Live Clipboard via AirChat-Drop.html", color = WhatsAppSubtleText, fontSize = 11.5.sp)
                                    }
                                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color(0xFF38BDF8))
                                }
                            }

                            // Action Card 2: Host or Join Nearby Offline Room
                            Surface(
                                onClick = { onOpenConnectDoor(1) },
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF131C21),
                                border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().testTag("quickstart_offline_hotspot")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = WhatsAppGreen.copy(alpha = 0.16f),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.WifiTethering, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(20.dp))
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("📡 Start Offline Wi-Fi / BLE Room", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                        Text("1-tap BLE auto-connect or zero-install :8080 browser join", color = WhatsAppSubtleText, fontSize = 11.5.sp)
                                    }
                                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = WhatsAppGreen)
                                }
                            }

                            // Action Card 3: Test Low-Signal AI & Wikipedia RAG
                            Surface(
                                onClick = {
                                    viewModel.sendMessage("/wiki captain of Mumbai Indians")
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF131C21),
                                border = BorderStroke(1.dp, Color(0xFFFFB74D).copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().testTag("quickstart_try_ai_wiki")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFFFFB74D).copy(alpha = 0.16f),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color(0xFFFFB74D), modifier = Modifier.size(20.dp))
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("🧠 Ask AI & Wikipedia", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                        Text("Tap to test '/wiki captain of Mumbai Indians' or use ✦ below", color = WhatsAppSubtleText, fontSize = 11.5.sp)
                                    }
                                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color(0xFFFFB74D))
                                }
                            }
                        }
                    }
                }
            }
            itemsIndexed(
                items = chronList.reversed(),
                key = { index, msg -> "${msg.id}_${msg.timestamp}_$index" }
            ) { revIndex, msg ->
                // O(1) index calculation instead of O(N^2) indexOfFirst scan on every rendered bubble
                val chronIndex = chronList.lastIndex - revIndex
                val prevMsg = if (chronIndex > 0) chronList[chronIndex - 1] else null
                val nextMsg = if (chronIndex in 0 until chronList.lastIndex) chronList[chronIndex + 1] else null

                val isSystem = msg.senderName == "System" || msg.senderId == "System"
                val isFirstInThread = if (isSystem) true else {
                    prevMsg == null || prevMsg.senderId != msg.senderId || prevMsg.senderName == "System" ||
                        (msg.timestamp - prevMsg.timestamp > 120_000L)
                }
                val isLastInThread = if (isSystem) true else {
                    nextMsg == null || nextMsg.senderId != msg.senderId || nextMsg.senderName == "System" ||
                        (nextMsg.timestamp - msg.timestamp > 120_000L)
                }

                val isMentioned = msg.message.contains("@${uiState.localUserName}", ignoreCase = true) || 
                    (uiState.localUsernameId.isNotBlank() && msg.message.contains(uiState.localUsernameId, ignoreCase = true))
                ChatBubble(
                    message = msg,
                    knownUserIds = uiState.knownUserIds,
                    isMentioned = isMentioned,
                    isPinned = msg.id == uiState.pinnedMessageId,
                    onPinMessage = { viewModel.togglePinMessage(msg.id) },
                    isFirstInThread = isFirstInThread,
                    isLastInThread = isLastInThread,
                    onUserClick = { onUserClick(msg) },
                    onSaveFile = { url -> viewModel.saveFileToDevice(context, url) },
                    onSaveImage = { url -> viewModel.saveImageToGallery(context, url) },
                    onOpenUrl = { url -> 
                        val isImage = com.aetherweb.app.MeshStorageManager.isImageFile(url)
                        if (isImage) {
                            fullScreenImageUrl = url
                        } else {
                            viewModel.downloadAndOpenFile(context, url)
                        }
                    },
                    onLaunchTool = { id, title, code, lang ->
                        activeToolToRun = ActiveToolInfo(id, title, code, lang)
                    }
                )
                if (isLastInThread) {
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }
        var text by remember { mutableStateOf("") }
        var showPollBuilder by remember { mutableStateOf(false) }
        val fileLauncher = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
            uri?.let { viewModel.shareFile(it) }
        }

        if (showPollBuilder) {
            PollBuilderDialog(
                onDismiss = { showPollBuilder = false },
                onStartPoll = { q, opts, uri ->
                    viewModel.startPoll(q, opts, uri)
                    showPollBuilder = false
                }
            )
        }

        ChatInput(
            text = text,
            onTextChange = { text = it },
            onSendMessage = { msg ->
                viewModel.sendMessage(
                    text = msg,
                    recipientId = uiState.activeDmPeerId
                )
                text = ""
            },
            onFilePick = { fileLauncher.launch("*/*") },
            onPollClick = { showPollBuilder = true },
            onIdeClick = null,
            onWhiteboardClick = null,
            onGatewayClick = {
                gatewayQueryInput = ""
                activeGatewayDialogType = "ask"
            },
            onClipboardPushClick = {
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                if (clipText.isNotEmpty()) {
                    viewModel.updateSharedClipboard(clipText)
                    android.widget.Toast.makeText(context, "📋 Pushed clipboard to Laptop & Mesh!", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(context, "Phone clipboard is empty", android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            onCameraClick = {
                photoPicker.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                )
            },
            onMicClick = {
                if (isRecording) {
                    isRecording = false
                    val file = audioRecorder.stopRecording()
                    if (file != null && file.exists()) {
                        try {
                            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            viewModel.shareFile(uri)
                        } catch (e: Exception) {
                            android.util.Log.e("AudioRecorder", "Failed to get URI", e)
                            android.widget.Toast.makeText(context, "Failed to attach audio", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        isRecording = true
                        audioRecorder.startRecording()
                    } else {
                        recordPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    }
                }
            },
            isRecording = isRecording
        )
    }
}

@Composable
fun VaultAndToolsTab(
    uiState: MeshState,
    viewModel: MeshViewModel,
    onShareFileClick: () -> Unit,
    onShowFileQr: (java.io.File) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = remember { context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var quickClipDraft by remember { mutableStateOf("") }
    val sharedFiles = remember(uiState.messages.size, refreshTrigger) {
        com.aetherweb.app.MeshStorageManager.getAllSharedFiles(context)
    }

    val cardBg = Color(0xFF131C21)
    val borderColor = Color(0xFF23323B)
    val skyBlue = Color(0xFF38BDF8)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B141B))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Focused File & Laptop Drop Strip (100% consumer file transfer focus)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                onClick = onShareFileClick,
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF0F2E22),
                border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.55f)),
                modifier = Modifier.weight(1f).height(68.dp).testTag("vault_share_file")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = "Share File", tint = WhatsAppGreen, modifier = Modifier.size(24.dp))
                    Column {
                        Text("Share File", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("To Chat & Laptop", color = WhatsAppSubtleText, fontSize = 11.sp)
                    }
                }
            }
            Surface(
                onClick = {
                    try {
                        val pin = uiState.webSessionPin.ifBlank { "482910" }
                        val ip = uiState.hotspotIp.ifBlank { com.aetherweb.app.NetworkUtils.getLocalIpAddress() }
                        val html = com.aetherweb.app.PocketCdnPacks.getDesktopDockHtml(pin, ip)
                        val dockFile = java.io.File(context.cacheDir, "AirChat-Drop.html")
                        dockFile.writeText(html, Charsets.UTF_8)
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            dockFile
                        )
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/html"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, "AirChat-Drop.html (Zero-QR Laptop Dock)")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Send AirChat-Drop.html to Laptop"))
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(context, "Open http://${uiState.hotspotIp.ifBlank { "192.168.43.1" }}:8080/dock on laptop", android.widget.Toast.LENGTH_LONG).show()
                    }
                },
                shape = RoundedCornerShape(14.dp),
                color = cardBg,
                border = BorderStroke(1.dp, skyBlue.copy(alpha = 0.45f)),
                modifier = Modifier.weight(1f).height(68.dp).testTag("vault_laptop_dock")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.LaptopMac, contentDescription = "Laptop Drop", tint = skyBlue, modifier = Modifier.size(22.dp))
                    Column {
                        Text("Laptop Drop", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("AirChat-Drop.html", color = WhatsAppSubtleText, fontSize = 11.sp)
                    }
                }
            }
        }

        // 2. Live Clipboard Card (1-tap Copy & Push, inline send)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = BorderStroke(1.dp, borderColor)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, tint = skyBlue, modifier = Modifier.size(18.dp))
                        Text("Clipboard", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = {
                                if (uiState.sharedClipboardText.isNotBlank()) {
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("AirChatClip", uiState.sharedClipboardText))
                                    android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = uiState.sharedClipboardText.isNotBlank(),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = if (uiState.sharedClipboardText.isNotBlank()) WhatsAppGreen else WhatsAppSubtleText, modifier = Modifier.size(17.dp))
                        }
                        FilledTonalButton(
                            onClick = {
                                val primary = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                if (!primary.isNullOrBlank()) {
                                    viewModel.updateSharedClipboard(primary)
                                    android.widget.Toast.makeText(context, "Pushed", android.widget.Toast.LENGTH_SHORT).show()
                                } else {
                                    android.widget.Toast.makeText(context, "Clipboard empty", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Color(0xFF1F2C34),
                                contentColor = WhatsAppGreen
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Push Clip", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (uiState.sharedClipboardText.isNotBlank()) {
                    Surface(
                        color = Color(0xFF0B141B),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = uiState.sharedClipboardText,
                            color = Color(0xFFE9EDEF),
                            fontSize = 12.sp,
                            maxLines = 3,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = quickClipDraft,
                        onValueChange = { quickClipDraft = it },
                        placeholder = { Text("Send text to laptop...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            if (quickClipDraft.isNotBlank()) {
                                viewModel.updateSharedClipboard(quickClipDraft.trim())
                                quickClipDraft = ""
                                android.widget.Toast.makeText(context, "Sent", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = quickClipDraft.isNotBlank()
                    ) {
                        Icon(Icons.Default.Send, contentDescription = "Push", tint = if (quickClipDraft.isNotBlank()) WhatsAppGreen else WhatsAppSubtleText)
                    }
                }
            }
        }

        // 3. Clean Files List
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Files (${sharedFiles.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFE9EDEF)
            )
            IconButton(onClick = { refreshTrigger++ }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = WhatsAppSubtleText, modifier = Modifier.size(18.dp))
            }
        }

        if (sharedFiles.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = cardBg,
                border = BorderStroke(1.dp, borderColor)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, tint = WhatsAppSubtleText)
                        Text("No files yet", color = WhatsAppSubtleText, fontSize = 13.sp)
                    }
                    TextButton(onClick = onShareFileClick) {
                        Text("+ Add", color = WhatsAppGreen, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                sharedFiles.take(30).forEach { fileInfo ->
                    val fileIcon = when {
                        fileInfo.isVideo -> Icons.Default.Movie
                        fileInfo.isAudio -> Icons.Default.MusicNote
                        fileInfo.isImage -> Icons.Default.Image
                        else -> Icons.Default.Description
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = cardBg,
                        border = BorderStroke(1.dp, borderColor)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(fileIcon, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    fileInfo.name,
                                    color = Color.White,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                                Text(fileInfo.formattedSize, color = WhatsAppSubtleText, fontSize = 11.sp)
                            }
                            IconButton(
                                onClick = {
                                    com.aetherweb.app.MeshStorageManager.findLocalFile(context, fileInfo.name)?.let { onShowFileQr(it) }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Default.QrCode2, contentDescription = "File QR", tint = skyBlue, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    val f = com.aetherweb.app.MeshStorageManager.findLocalFile(context, fileInfo.name)
                                    if (f != null) {
                                        val uri = com.aetherweb.app.MeshStorageManager.getFileProviderUri(context, f)
                                        if (uri != null) {
                                            val mime = com.aetherweb.app.MeshStorageManager.getMimeType(f.name)
                                            val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(uri, mime)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            try {
                                                context.startActivity(Intent.createChooser(openIntent, "Open ${f.name}"))
                                            } catch (_: Exception) {
                                                android.widget.Toast.makeText(context, "No app to open", android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    if (fileInfo.isVideo || fileInfo.isAudio) Icons.Default.PlayArrow else Icons.Default.OpenInNew,
                                    contentDescription = "Open",
                                    tint = WhatsAppGreen,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun RadarScreen(
    viewModel: MeshViewModel,
    onOpenDm: (String, String) -> Unit = { id, name -> viewModel.startDmFromRadar(id, name) }
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var isEcoMode by remember { mutableStateOf(false) }

    // On-demand hardware lifecycle: start location tracking ONLY while RadarScreen is displayed
    // and stop immediately upon exiting to preserve 100% idle battery.
    DisposableEffect(isEcoMode) {
        viewModel.startLocationTracking(context, ecoMode = isEcoMode)
        viewModel.pingRadarLocation()
        onDispose {
            viewModel.stopLocationTracking()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        com.aetherweb.app.RadarView(
            userLocations = uiState.userLocations,
            myId = MeshNetworkManager.localNodeId,
            knownUserNames = uiState.knownUsers,
            connectedNodes = uiState.connectedNodes,
            webClients = uiState.approvedSpectators,
            isEcoMode = isEcoMode,
            onToggleEco = { newEco -> isEcoMode = newEco },
            onRefreshLocation = { viewModel.pingRadarLocation() },
            onNodeAction = { nodeId, nodeName, action ->
                val hostIp = uiState.discoveredHostIp.orEmpty()
                val resolvedPeerIp = when {
                    nodeId.startsWith("web_") -> nodeId.removePrefix("web_")
                    nodeId.contains(".") -> nodeId
                    !uiState.isHotspotActive && hostIp.isNotBlank() -> hostIp
                    else -> com.aetherweb.app.MeshNetworkManager.wifiSocketManager?.activeConnections?.keys?.firstOrNull() ?: ""
                }
                if (action == "call" || action == "video") {
                    com.aetherweb.app.CallManager.initiateCall(
                        peerId = nodeId,
                        peerName = nodeName,
                        peerIp = resolvedPeerIp,
                        isVideo = (action == "video")
                    ) { payload ->
                        com.aetherweb.app.MeshNetworkManager.meshRouter.routeLocalMessage(payload)
                        com.aetherweb.app.MeshNetworkManager.webServerManager?.broadcastMessage(payload, com.aetherweb.app.MeshNetworkManager.localNodeId)
                    }
                } else if (action == "chat") {
                    onOpenDm(nodeId, nodeName)
                }
            }
        )
    }
}


