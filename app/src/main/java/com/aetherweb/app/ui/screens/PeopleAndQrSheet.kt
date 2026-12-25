package com.aetherweb.app.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aetherweb.app.MeshNetworkManager
import com.aetherweb.app.MeshState
import com.aetherweb.app.QRCodeImage
import com.aetherweb.app.hybrid.NetworkFabricManager
import com.aetherweb.app.hybrid.QrCodeDecoder
import com.aetherweb.app.hybrid.SavedContact
import com.aetherweb.app.hybrid.SavedContactsStore

/**
 * Clean People, Follow/Save @ID & QR Sheet:
 * - Tab 0 ("People"): Nearby phones right now + Saved/Following @handles (strict real-ID validation)
 * - Tab 1 ("My QR"): Explicit My ID Link vs Web Browser URL QR, copyable Web URL, and Hotspot SSID/Password
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleAndQrSheet(
    uiState: MeshState,
    initialTab: Int = 0,
    onDismiss: () -> Unit,
    onOpenDm: (peerId: String, peerName: String) -> Unit,
    onAudioCall: (peerId: String, peerName: String) -> Unit,
    onVideoCall: (peerId: String, peerName: String) -> Unit,
    onToggleHotspotFallback: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    val savedContacts by SavedContactsStore.contacts.collectAsStateWithLifecycle()
    val fabric by NetworkFabricManager.state.collectAsStateWithLifecycle()
    var addIdInput by remember { mutableStateOf("") }
    var addIdError by remember { mutableStateOf<String?>(null) }
    var showWebQr by remember { mutableStateOf(false) }
    var revealHotspotPwd by remember { mutableStateOf(false) }

    val localId = remember { MeshNetworkManager.localNodeId.ifBlank { "local" } }
    val localName = uiState.localUserName.ifBlank { "AirChat User" }
    val localHandle = remember(uiState.localUsernameId, localName) {
        SavedContactsStore.normalizeHandle(uiState.localUsernameId.ifBlank { localName })
    }
    val idLinkPayload = remember(localId, localName, localHandle) {
        SavedContactsStore.buildShareIdentityText(localId, localName, localHandle)
    }
    val webPortalUrl = remember(fabric.wifiIp, uiState.isHotspotActive) {
        val ip = fabric.wifiIp.orEmpty()
        when {
            uiState.isHotspotActive -> "http://192.168.43.1:8080/"
            ip.isNotBlank() && ip != "0.0.0.0" && ip != "127.0.0.1" -> "http://$ip:8080/"
            else -> null
        }
    }
    val activeQrPayload = if (showWebQr && webPortalUrl != null) webPortalUrl else idLinkPayload

    fun copyToClipboard(label: String, value: String, toast: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
    }

    fun handleDecodedQr(decoded: String?) {
        if (decoded.isNullOrBlank()) {
            addIdError = "No QR code found. Try moving closer in good lighting."
            return
        }
        val relayCfg = com.aetherweb.app.hybrid.RelayConfigStore.decodeRelayLink(decoded)
        if (relayCfg != null) {
            com.aetherweb.app.hybrid.AppHybridRuntime.connectAndPersistRelay(
                context,
                relayCfg.url,
                relayCfg.roomId,
                relayCfg.passphrase
            )
            addIdError = null
            Toast.makeText(context, "Online relay paired (${relayCfg.roomId})", Toast.LENGTH_SHORT).show()
            return
        }
        val parsed = SavedContactsStore.parseShareIdentity(decoded)
        if (parsed != null) {
            val saved = SavedContactsStore.followOrUpdate(parsed.peerId, parsed.displayName, parsed.handle)
            addIdError = null
            Toast.makeText(context, "Saved ${saved.displayName} (${saved.handle})", Toast.LENGTH_SHORT).show()
        } else {
            addIdInput = decoded
            addIdError = null
            Toast.makeText(context, "QR read: copied into box", Toast.LENGTH_SHORT).show()
        }
    }

    val qrCameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        handleDecodedQr(bitmap?.let { QrCodeDecoder.decodeBitmap(it) })
    }
    val qrCameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching { qrCameraLauncher.launch(null) }
                .onFailure { Toast.makeText(context, "Camera unavailable", Toast.LENGTH_SHORT).show() }
        } else {
            Toast.makeText(context, "Camera permission needed to scan QR", Toast.LENGTH_SHORT).show()
        }
    }
    val qrGalleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bmp = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { dec, _, _ ->
                    dec.isMutableRequired = false
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
            }
        }.getOrNull()
        handleDecodedQr(bmp?.let { QrCodeDecoder.decodeBitmap(it) })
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
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (tab == 0) "People & Saved IDs" else "My ID & QR",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("people_sheet_close_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onBackground)
                }
            }

            PrimaryTabRow(
                selectedTabIndex = tab,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text("People", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.testTag("people_tab_list")
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text("My QR & Link", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.testTag("people_tab_qr")
                )
            }

            Spacer(Modifier.height(12.dp))

            if (tab == 0) {
                val nearbyIds = uiState.connectedNodes.toList()
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = addIdInput,
                                    onValueChange = {
                                        addIdInput = it
                                        if (addIdError != null) addIdError = null
                                    },
                                    placeholder = { Text("Paste airchat://id/… link", fontSize = 13.sp) },
                                    singleLine = true,
                                    isError = addIdError != null,
                                    modifier = Modifier.weight(1f).testTag("people_add_id_input")
                                )
                                Button(
                                    onClick = {
                                        val parsed = SavedContactsStore.parseShareIdentity(addIdInput)
                                        if (parsed != null) {
                                            val saved = SavedContactsStore.followOrUpdate(parsed.peerId, parsed.displayName, parsed.handle)
                                            addIdInput = ""
                                            addIdError = null
                                            Toast.makeText(context, "Saved ${saved.displayName} (${saved.handle})", Toast.LENGTH_SHORT).show()
                                        } else {
                                            // Match a plain @handle ONLY against a real nearby peer so we never invent fake IDs
                                            val norm = SavedContactsStore.normalizeHandle(addIdInput)
                                            val matchedNode = if (norm.isNotEmpty()) {
                                                nearbyIds.firstOrNull { node ->
                                                    val nodeName = uiState.knownUsers[node.id] ?: node.name
                                                    val nodeHandle = SavedContactsStore.normalizeHandle(
                                                        uiState.knownUserIds[node.id]?.ifBlank { nodeName } ?: nodeName
                                                    )
                                                    nodeHandle.equals(norm, ignoreCase = true)
                                                }
                                            } else null
                                            if (matchedNode != null) {
                                                val realName = uiState.knownUsers[matchedNode.id] ?: matchedNode.name
                                                val saved = SavedContactsStore.followOrUpdate(matchedNode.id, realName, norm)
                                                addIdInput = ""
                                                addIdError = null
                                                Toast.makeText(context, "Saved nearby friend ${saved.handle}", Toast.LENGTH_SHORT).show()
                                            } else {
                                                addIdError = "Paste their full airchat://id/ link or tap Follow when they're nearby."
                                            }
                                        }
                                    },
                                    enabled = addIdInput.isNotBlank(),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("people_add_id_button")
                                ) {
                                    Text("Save", fontSize = 12.5.sp)
                                }
                            }
                            if (addIdError != null) {
                                Text(
                                    text = addIdError!!,
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 11.5.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                        if (hasCam) {
                                            runCatching { qrCameraLauncher.launch(null) }
                                                .onFailure { Toast.makeText(context, "Camera unavailable", Toast.LENGTH_SHORT).show() }
                                        } else {
                                            qrCameraPermLauncher.launch(Manifest.permission.CAMERA)
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("people_scan_qr_camera_button")
                                ) {
                                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Scan QR", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        qrGalleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("people_scan_qr_gallery_button")
                                ) {
                                    Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("QR Image", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    item {
                        Text(
                            text = "Nearby Now (${nearbyIds.size})",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    if (nearbyIds.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        "No phones found automatically yet.",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        "Same Wi-Fi, Bluetooth, and Wi-Fi Aware connect automatically. Or share your QR / start a local hotspot.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.5.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { tab = 1 },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Show My QR", fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = onToggleHotspotFallback,
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text(if (uiState.isHotspotActive) "Hotspot ON" else "Start Hotspot", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        items(nearbyIds, key = { "near_${it.id}" }) { node ->
                            val peerId = node.id
                            val name = uiState.knownUsers[peerId] ?: node.name.ifBlank { "User ${peerId.take(4)}" }
                            val handle = SavedContactsStore.normalizeHandle(
                                uiState.knownUserIds[peerId]?.ifBlank { name } ?: name
                            )
                            val following = savedContacts.any { it.peerId == peerId }
                            PersonRowCard(
                                displayName = name,
                                handle = handle,
                                badge = "Nearby",
                                isFollowing = following,
                                onChat = { onDismiss(); onOpenDm(peerId, name) },
                                onToggleFollow = {
                                    if (following) SavedContactsStore.unfollow(peerId)
                                    else SavedContactsStore.followOrUpdate(peerId, name, handle)
                                },
                                onAudioCall = { onDismiss(); onAudioCall(peerId, name) },
                                onVideoCall = { onDismiss(); onVideoCall(peerId, name) }
                            )
                        }
                    }

                    item {
                        Text(
                            text = "Following / Saved (${savedContacts.size})",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    if (savedContacts.isEmpty()) {
                        item {
                            Text(
                                "Tap Follow on anyone nearby or open their airchat://id link to keep your chat history.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    } else {
                        items(savedContacts, key = { "saved_${it.peerId}" }) { contact: SavedContact ->
                            val onlineNearby = uiState.connectedNodes.any { it.id == contact.peerId }
                            PersonRowCard(
                                displayName = contact.displayName,
                                handle = contact.handle,
                                badge = if (onlineNearby) "Nearby" else "Saved",
                                isFollowing = true,
                                onChat = { onDismiss(); onOpenDm(contact.peerId, contact.displayName) },
                                onToggleFollow = { SavedContactsStore.unfollow(contact.peerId) },
                                onAudioCall = { onDismiss(); onAudioCall(contact.peerId, contact.displayName) },
                                onVideoCall = { onDismiss(); onVideoCall(contact.peerId, contact.displayName) }
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(localName, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text(localHandle, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)

                                if (webPortalUrl != null) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(
                                            selected = !showWebQr,
                                            onClick = { showWebQr = false },
                                            label = { Text("My ID Link", fontSize = 12.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("qr_mode_id_chip")
                                        )
                                        FilterChip(
                                            selected = showWebQr,
                                            onClick = { showWebQr = true },
                                            label = { Text("Web Browser", fontSize = 12.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("qr_mode_web_chip")
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color.White,
                                    modifier = Modifier.size(200.dp).padding(6.dp)
                                ) {
                                    QRCodeImage(
                                        content = activeQrPayload,
                                        modifier = Modifier.fillMaxSize().padding(8.dp)
                                    )
                                }
                                Text(
                                    text = if (showWebQr && webPortalUrl != null)
                                        "Scan with any phone camera to open AirChat in a browser — no app install needed."
                                    else
                                        "Scan with a phone camera to open AirChat and save your real @ID link.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { copyToClipboard("AirChat ID", idLinkPayload, "ID link copied") },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("people_copy_id_button")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Copy ID", fontSize = 12.5.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onToggleHotspotFallback,
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("people_hotspot_fallback_button")
                                    ) {
                                        Text(if (uiState.isHotspotActive) "Hotspot ON" else "Local Hotspot", fontSize = 12.5.sp)
                                    }
                                }
                            }
                        }
                    }

                    // Always show the exact copyable Web URL when on Wi-Fi or Hotspot
                    if (webPortalUrl != null) {
                        item {
                            CredentialRowCard(
                                title = "Web Browser URL (laptop / iPhone / any browser)",
                                value = webPortalUrl,
                                onCopy = { copyToClipboard("AirChat Web URL", webPortalUrl, "Web URL copied") },
                                copyTestTag = "people_copy_web_url_button"
                            )
                        }
                    }

                    // Always show Hotspot SSID & Password with eye toggle when Local Hotspot is active
                    if (uiState.isHotspotActive && uiState.hotspotSsid.isNotBlank()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().testTag("people_hotspot_credentials_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Default.WifiTethering, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                        Text(
                                            "Local Hotspot Credentials",
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.5.sp
                                        )
                                    }
                                    InlineCopyRow(
                                        label = "Wi-Fi Name",
                                        value = uiState.hotspotSsid,
                                        onCopy = { copyToClipboard("Hotspot Name", uiState.hotspotSsid, "Wi-Fi name copied") }
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Password", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                                            Text(
                                                text = if (revealHotspotPwd) uiState.hotspotPassword else "••••••••••••",
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp
                                            )
                                        }
                                        IconButton(onClick = { revealHotspotPwd = !revealHotspotPwd }) {
                                            Icon(
                                                if (revealHotspotPwd) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (revealHotspotPwd) "Hide password" else "Show password",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = { copyToClipboard("Hotspot Password", uiState.hotspotPassword, "Password copied") }
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy password", tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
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
private fun CredentialRowCard(
    title: String,
    value: String,
    onCopy: () -> Unit,
    copyTestTag: String
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                Text(
                    value,
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onCopy,
                modifier = Modifier.testTag(copyTestTag)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun InlineCopyRow(
    label: String,
    value: String,
    onCopy: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            Text(
                value,
                color = MaterialTheme.colorScheme.onSurface,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onCopy) {
            Icon(Icons.Default.ContentCopy, contentDescription = "Copy $label", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun PersonRowCard(
    displayName: String,
    handle: String,
    badge: String,
    isFollowing: Boolean,
    onChat: () -> Unit,
    onToggleFollow: () -> Unit,
    onAudioCall: () -> Unit,
    onVideoCall: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onChat)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = displayName.take(1).uppercase(),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$handle • $badge",
                    color = if (badge == "Nearby") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = onToggleFollow,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = if (isFollowing) "Saved" else "Follow",
                    color = if (isFollowing) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            IconButton(onClick = onAudioCall) {
                Icon(Icons.Default.Call, contentDescription = "Audio call", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onVideoCall) {
                Icon(Icons.Default.Videocam, contentDescription = "Video call", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
    }
}
