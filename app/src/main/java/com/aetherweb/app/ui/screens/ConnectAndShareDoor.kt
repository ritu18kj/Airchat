package com.aetherweb.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aetherweb.app.MeshState
import com.aetherweb.app.MeshViewModel
import com.aetherweb.app.NetworkUtils
import com.aetherweb.app.QRCodeImage
import com.aetherweb.app.ui.components.WhatsAppGreen
import com.aetherweb.app.ui.components.WhatsAppSubtleText

/**
 * Minimal Bitchat + LocalSend Connect & Share screen.
 * Zero paragraphs: instant QR code, 1-tap copy URL, inline PIN/5G toggle, and live Nearby list.
 */
@Composable
fun ConnectAndShareDoor(
    uiState: MeshState,
    viewModel: MeshViewModel,
    context: Context,
    initialMode: Int = 0,
    onDismiss: () -> Unit,
    onOpenRoomSetup: () -> Unit,
    onOpenDmWithPeer: (String, String) -> Unit
) {
    val clipboard = remember { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    var selectedMode by remember(initialMode, uiState.isHotspotActive) {
        mutableIntStateOf(
            if (initialMode == 1 || uiState.isHotspotActive) 1 else 0
        )
    }
    var laptopQrIsDock by remember { mutableStateOf(true) }
    var hotspotQrStep by remember { mutableIntStateOf(0) }
    var showManualIp by remember { mutableStateOf(false) }
    var manualIpInput by remember { mutableStateOf("") }
    var revealHotspotPwd by remember { mutableStateOf(false) }

    val skyBlue = Color(0xFF38BDF8)
    val cardBg = Color(0xFF131C21)
    val borderStrokeColor = Color(0xFF23323B)

    val wifiIp = remember(uiState.isWifiConnected, uiState.isHotspotActive) { NetworkUtils.getWifiIp() }
    val hotspotIp = remember(uiState.isHotspotActive, uiState.hotspotIp) {
        uiState.hotspotIp.ifBlank { NetworkUtils.getHotspotIp() ?: "192.168.43.1" }
    }
    val activeLanIp = wifiIp ?: if (uiState.isHotspotActive) hotspotIp else NetworkUtils.getLocalIpAddress()
    val displayPin = uiState.webSessionPin.ifBlank { "482910" }
    val formattedPin = if (displayPin.length == 6) "${displayPin.take(3)}-${displayPin.takeLast(3)}" else displayPin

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
                // 1. Minimal Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("connect_door_back")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }
                        Text(
                            "Connect",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                    FilledTonalButton(
                        onClick = { viewModel.shareAppApk(context) },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF1F2C34),
                            contentColor = WhatsAppGreen
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("share_apk_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("APK", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // 2. Clean 2-Mode Switcher
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF172229),
                    border = BorderStroke(1.dp, borderStrokeColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            0 to "Wi-Fi / Laptop",
                            1 to if (uiState.isHotspotActive) "● Hotspot (ON)" else "Hotspot"
                        ).forEach { (idx, label) ->
                            val selected = selectedMode == idx
                            Surface(
                                onClick = { selectedMode = idx },
                                shape = RoundedCornerShape(9.dp),
                                color = if (selected) WhatsAppGreen else Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 40.dp)
                                    .testTag(if (idx == 0) "mode_same_wifi" else "mode_offline_hotspot")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color.Black else Color(0xFFD1D7DB)
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Hero QR Card (Front & Center — Zero Paragraphs)
                if (selectedMode == 0) {
                    val targetUrl = if (laptopQrIsDock) {
                        "http://$activeLanIp:8080/desktop-dock"
                    } else {
                        "http://$activeLanIp:8080"
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = cardBg),
                        border = BorderStroke(1.dp, borderStrokeColor)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (activeLanIp.isNotBlank() && activeLanIp != "127.0.0.1") {
                                Surface(color = Color.White, shape = RoundedCornerShape(16.dp)) {
                                    QRCodeImage(
                                        content = targetUrl,
                                        modifier = Modifier.size(196.dp).padding(10.dp)
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = laptopQrIsDock,
                                    onClick = { laptopQrIsDock = true },
                                    label = { Text("Drop Tile", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                                )
                                FilterChip(
                                    selected = !laptopQrIsDock,
                                    onClick = { laptopQrIsDock = false },
                                    label = { Text("WebChat", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                                )
                            }

                            // Inline URL + Copy + Open
                            Surface(
                                color = Color(0xFF0B141B),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, borderStrokeColor),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = targetUrl,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = skyBlue,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboard.setPrimaryClip(ClipData.newPlainText("AirChat URL", targetUrl))
                                            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.testTag("copy_laptop_url_button")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy URL", tint = WhatsAppGreen, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = {
                                            try {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
                                            } catch (_: Exception) {
                                                Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Default.OpenInNew, contentDescription = "Open", tint = Color(0xFFD1D7DB), modifier = Modifier.size(18.dp))
                                    }
                                }
                            }

                            // If Hotspot is currently active, also show the Wi-Fi Name & Password right here in Wi-Fi / Laptop mode!
                            if (uiState.isHotspotActive && uiState.hotspotSsid.isNotBlank()) {
                                Surface(
                                    color = Color(0xFF0B141B),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "Wi-Fi: ${uiState.hotspotSsid}",
                                                color = Color.White,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "Pass: ${if (revealHotspotPwd) uiState.hotspotPassword else "••••••••"}",
                                                color = if (revealHotspotPwd) WhatsAppGreen else WhatsAppSubtleText,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            )
                                        }
                                        IconButton(onClick = { revealHotspotPwd = !revealHotspotPwd }) {
                                            Icon(
                                                if (revealHotspotPwd) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (revealHotspotPwd) "Hide Password" else "Show Password",
                                                tint = Color(0xFFD1D7DB),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(onClick = { viewModel.copyHotspotInfoToClipboard(context) }) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = WhatsAppGreen, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = borderStrokeColor)

                            // Compact 1-Line PIN + 5G Bridge Switch
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Default.Public, contentDescription = null, tint = if (uiState.isCloudBridgeEnabled) skyBlue else WhatsAppSubtleText, modifier = Modifier.size(18.dp))
                                    Text("5G PIN", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Surface(
                                        color = Color(0xFF1F2C34),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.clickable {
                                            clipboard.setPrimaryClip(ClipData.newPlainText("AirChat PIN", displayPin))
                                            Toast.makeText(context, "PIN $displayPin copied", Toast.LENGTH_SHORT).show()
                                        }
                                    ) {
                                        Text(
                                            text = formattedPin,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = WhatsAppGreen,
                                            fontSize = 13.sp,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Switch(
                                    checked = uiState.isCloudBridgeEnabled,
                                    onCheckedChange = { enabled ->
                                        viewModel.toggleCloudBridge(enabled = enabled, customPin = displayPin)
                                    }
                                )
                            }
                        }
                    }
                } else {
                    // MODE 1: OFFLINE HOTSPOT
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = cardBg),
                        border = BorderStroke(1.dp, if (uiState.isHotspotActive) WhatsAppGreen.copy(alpha = 0.55f) else borderStrokeColor)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (uiState.isHotspotActive) {
                                val hotspotPortalUrl = "http://$hotspotIp:8080"
                                val qrContent = if (hotspotQrStep == 0) {
                                    "WIFI:T:WPA;S:${uiState.hotspotSsid};P:${uiState.hotspotPassword};;"
                                } else {
                                    if (uiState.webSessionKeyHex.isNotEmpty())
                                        "$hotspotPortalUrl/#key=${uiState.webSessionKeyHex}&salt=${uiState.webSessionSaltHex}"
                                    else hotspotPortalUrl
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = hotspotQrStep == 0,
                                        onClick = { hotspotQrStep = 0 },
                                        label = { Text("1. Wi-Fi", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                                    )
                                    FilterChip(
                                        selected = hotspotQrStep == 1,
                                        onClick = { hotspotQrStep = 1 },
                                        label = { Text("2. WebChat", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                                    )
                                }

                                Surface(color = Color.White, shape = RoundedCornerShape(16.dp)) {
                                    QRCodeImage(
                                        content = qrContent,
                                        modifier = Modifier.size(196.dp).padding(10.dp)
                                    )
                                }

                                // Masked Password Row (`SSID` · `••••••••` [👁] [📋] [📌])
                                Surface(
                                    color = Color(0xFF0B141B),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, borderStrokeColor),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                uiState.hotspotSsid,
                                                color = Color.White,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                if (revealHotspotPwd) uiState.hotspotPassword else "••••••••",
                                                color = if (revealHotspotPwd) WhatsAppGreen else WhatsAppSubtleText,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            )
                                        }
                                        IconButton(
                                            onClick = { revealHotspotPwd = !revealHotspotPwd },
                                            modifier = Modifier.testTag("toggle_hotspot_pwd_visibility")
                                        ) {
                                            Icon(
                                                if (revealHotspotPwd) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (revealHotspotPwd) "Hide Password" else "Show Password",
                                                tint = Color(0xFFD1D7DB),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(onClick = { viewModel.copyHotspotInfoToClipboard(context) }) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = WhatsAppGreen, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = {
                                            viewModel.shareHotspotToChatAndPin()
                                            Toast.makeText(context, "Pinned in chat", Toast.LENGTH_SHORT).show()
                                            onDismiss()
                                        }) {
                                            Icon(Icons.Default.PushPin, contentDescription = "Pin", tint = skyBlue, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            } else {
                                Spacer(Modifier.height(4.dp))
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFF1F2C34),
                                    modifier = Modifier.size(52.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.WifiTethering, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(26.dp))
                                    }
                                }
                                Text("Offline Hotspot", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }

                            HorizontalDivider(color = borderStrokeColor)

                            // Auto-Beam Password (BLE) 1-line switch (Default ON)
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
                                        Icons.Default.BluetoothAudio,
                                        contentDescription = null,
                                        tint = if (uiState.autoShareHotspotOverBle) WhatsAppGreen else WhatsAppSubtleText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        "Auto-Beam Password (BLE)",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                }
                                Switch(
                                    checked = uiState.autoShareHotspotOverBle,
                                    onCheckedChange = { viewModel.toggleAutoShareHotspotOverBle(it) },
                                    modifier = Modifier.testTag("auto_beam_pwd_switch")
                                )
                            }

                            if (uiState.isHotspotActive) {
                                OutlinedButton(
                                    onClick = { viewModel.toggleHotspot() },
                                    border = BorderStroke(1.dp, Color(0xFFEF5350)),
                                    modifier = Modifier.fillMaxWidth().testTag("toggle_hotspot_door_button")
                                ) {
                                    Text("Stop Hotspot", color = Color(0xFFEF5350), fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(
                                    onClick = onOpenRoomSetup,
                                    colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen),
                                    modifier = Modifier.fillMaxWidth().testTag("toggle_hotspot_door_button")
                                ) {
                                    Text("Start Hotspot", color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // 4. Compact Nearby Devices List
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg),
                    border = BorderStroke(1.dp, borderStrokeColor)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Nearby",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = Color.White
                            )
                            TextButton(
                                onClick = {
                                    viewModel.announceIdentityNow()
                                    Toast.makeText(context, "Announced ${uiState.localUsernameId}", Toast.LENGTH_SHORT).show()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("announce_now_button")
                            ) {
                                Icon(Icons.Default.Sensors, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Announce", color = WhatsAppGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        val hasDiscovered = uiState.connectedNodes.isNotEmpty() ||
                            uiState.approvedSpectators.isNotEmpty() ||
                            uiState.favoriteDeviceIps.isNotEmpty()

                        if (!hasDiscovered) {
                            Row(
                                modifier = Modifier.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(WhatsAppGreen))
                                Text("Searching nearby...", fontSize = 12.sp, color = WhatsAppSubtleText)
                            }
                        } else {
                            uiState.connectedNodes.forEach { node ->
                                val alias = uiState.knownUsers[node.id] ?: node.name.ifBlank { "Phone" }
                                NearbyDeviceRow(
                                    icon = Icons.Default.PhoneAndroid,
                                    iconTint = WhatsAppGreen,
                                    alias = alias,
                                    isFavorite = false,
                                    showFavoriteToggle = false,
                                    actionLabel = "Chat",
                                    onAction = {
                                        onOpenDmWithPeer(node.id, alias)
                                        onDismiss()
                                    }
                                )
                            }
                            uiState.approvedSpectators.forEach { ip ->
                                val isFav = uiState.favoriteDeviceIps.contains(ip)
                                NearbyDeviceRow(
                                    icon = Icons.Default.Laptop,
                                    iconTint = skyBlue,
                                    alias = uiState.knownUsers["web_$ip"] ?: "Laptop ($ip)",
                                    isFavorite = isFav,
                                    showFavoriteToggle = true,
                                    onToggleFavorite = { viewModel.toggleFavoriteIp(ip) },
                                    actionLabel = "Chat",
                                    onAction = {
                                        onOpenDmWithPeer("web_$ip", "Laptop ($ip)")
                                        onDismiss()
                                    }
                                )
                            }
                            uiState.favoriteDeviceIps.filter { it !in uiState.approvedSpectators }.forEach { favIp ->
                                NearbyDeviceRow(
                                    icon = Icons.Default.Devices,
                                    iconTint = Color(0xFFFFB74D),
                                    alias = favIp,
                                    isFavorite = true,
                                    showFavoriteToggle = true,
                                    onToggleFavorite = { viewModel.toggleFavoriteIp(favIp) },
                                    actionLabel = "Link",
                                    onAction = {
                                        viewModel.manuallyConnectToIp(favIp)
                                        Toast.makeText(context, "Linking $favIp...", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                        }
                    }
                }

                // 5. Minimal Collapsible Manual IP Entry
                Column(modifier = Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = { showManualIp = !showManualIp },
                        modifier = Modifier.align(Alignment.CenterHorizontally).testTag("troubleshoot_accordion")
                    ) {
                        Text(
                            if (showManualIp) "Hide Manual IP ▴" else "Manual IP / Help ▾",
                            color = WhatsAppSubtleText,
                            fontSize = 12.sp
                        )
                    }

                    AnimatedVisibility(visible = showManualIp) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = cardBg),
                            border = BorderStroke(1.dp, borderStrokeColor)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = manualIpInput,
                                        onValueChange = { manualIpInput = it.trim() },
                                        placeholder = { Text("192.168.1.45", fontSize = 12.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = {
                                            if (manualIpInput.isNotBlank()) {
                                                viewModel.toggleFavoriteIp(manualIpInput)
                                                viewModel.manuallyConnectToIp(manualIpInput)
                                                Toast.makeText(context, "Linking $manualIpInput", Toast.LENGTH_SHORT).show()
                                                manualIpInput = ""
                                            }
                                        },
                                        enabled = manualIpInput.isNotBlank(),
                                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen)
                                    ) {
                                        Text("Link", color = Color.Black, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(
                                    "• Same Wi-Fi (or toggle 5G PIN on guest Wi-Fi)\n• Windows: set Wi-Fi to Private • Pause VPN",
                                    fontSize = 11.sp,
                                    color = WhatsAppSubtleText,
                                    lineHeight = 16.sp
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
private fun NearbyDeviceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    alias: String,
    isFavorite: Boolean,
    showFavoriteToggle: Boolean,
    onToggleFavorite: () -> Unit = {},
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0E171C))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            alias,
            color = Color.White,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (showFavoriteToggle) {
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = "Favorite",
                    tint = if (isFavorite) Color(0xFFFFB74D) else WhatsAppSubtleText,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
        TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
            Text(actionLabel, color = WhatsAppGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
    }
}
