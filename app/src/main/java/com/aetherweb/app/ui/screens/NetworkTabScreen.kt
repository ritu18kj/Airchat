package com.aetherweb.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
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
import com.aetherweb.app.*
import com.aetherweb.app.ui.components.WhatsAppGreen
import com.aetherweb.app.ui.components.WhatsAppSubtleText
import java.io.File

/**
 * Tab 3: Pure Local-First Network, Zero-Install Side-Rail Portal & Offline APK Seeder.
 *
 * Replaces all legacy bloat (IDE, Games, Polls, Canvas, Cloud Bridge, SIM Hub) with the
 * exact 5 high-level local networking tools that beat BitChat + LocalSend:
 * 1. Zero-Disruption Radio Status (Same Wi-Fi LAN + BLE Mesh Eco Standby)
 * 2. Responsive Side-Rail Browser Portal QR (http://<ip>:8080 — zero SSL warning, zero app)
 * 3. 1-Tap Offline APK Seeder (http://<ip>:8080/download-apk — 1 phone seeds entire room)
 * 4. Room Passcode Isolation + Direct Hub IP Fallback (for strict routers)
 * 5. OEM Battery Keep-Alive + Uncompressed Offline File Drop
 */
@Composable
fun NetworkTabScreen(
    uiState: MeshState,
    onToggleHotspot: () -> Unit,
    onShareFileClick: () -> Unit,
    onShowFileQr: (File) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val intercomState by IntercomEngine.state.collectAsStateWithLifecycle()

    val lanIp = remember(uiState.hotspotIp, uiState.isHotspotActive) {
        NetworkUtils.getHotspotIp()?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
            ?: NetworkUtils.getWifiIp()?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
            ?: uiState.hotspotIp.takeIf { it.isNotBlank() && it != "127.0.0.1" }
            ?: ""
    }
    val hasValidLan = lanIp.isNotBlank() && lanIp != "127.0.0.1"
    val portalUrl = if (hasValidLan) "http://$lanIp:8080" else ""
    val apkSeedUrl = if (hasValidLan) "http://$lanIp:8080/download-apk" else ""

    var qrModeApk by remember { mutableStateOf(false) }
    var showAcapLab by remember { mutableStateOf(false) }
    val acapMode by com.aetherweb.app.acap.AcapEngine.modeController.currentMode.collectAsStateWithLifecycle()
    val acapDtnCount by com.aetherweb.app.acap.AcapEngine.dtnPendingCount.collectAsStateWithLifecycle()
    var passcodeDraft by remember(intercomState.roomPasscode) { mutableStateOf(intercomState.roomPasscode) }
    var hubIpDraft by remember(intercomState.manualHubIp) { mutableStateOf(intercomState.manualHubIp) }
    var sharedFiles by remember { mutableStateOf(MeshStorageManager.getAllSharedFiles(context)) }

    val isBatteryUnrestricted = remember(context) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            } else true
        } catch (_: Exception) {
            false
        }
    }

    fun copyUrl(label: String, url: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, url))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B141A))
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live Zero-Cloud Transport Telemetry (Mobile & Laptop Internet Untouched)
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF131C21),
                border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("network_radio_status_card")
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(WhatsAppGreen)
                            )
                            Text(
                                text = "Pure Offline Local Stack",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = WhatsAppGreen.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "0 Cloud · 0 MB",
                                color = WhatsAppGreen,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TransportMiniPill(
                            icon = Icons.Default.Wifi,
                            title = if (uiState.isHotspotActive) "Offline Hotspot" else "Same Wi-Fi LAN",
                            value = if (hasValidLan) lanIp else "Not on Wi-Fi",
                            accent = WhatsAppGreen,
                            modifier = Modifier.weight(1f)
                        )
                        TransportMiniPill(
                            icon = Icons.Default.Bluetooth,
                            title = "BLE Mesh",
                            value = if (uiState.isScanning) "Eco Standby" else "Idle",
                            accent = Color(0xFF38BDF8),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text(
                        text = "Stays on your existing Wi-Fi router — mobile & laptop internet remain 100% unaffected.",
                        color = WhatsAppSubtleText,
                        fontSize = 11.5.sp
                    )
                }
            }
        }

        // 1b. ACAP v1 Adaptive Network Engine & Chaos Stress Lab
        item {
            Surface(
                onClick = { showAcapLab = true },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("network_acap_lab_card")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Hub,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = androidx.compose.ui.res.stringResource(com.aetherweb.app.R.string.acap_card_title),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.5.sp
                        )
                        Text(
                            text = if (acapDtnCount > 0) "Active • $acapDtnCount message(s) waiting to send" else "Working automatically",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = androidx.compose.ui.res.stringResource(com.aetherweb.app.R.string.acap_card_subtitle),
                            color = WhatsAppSubtleText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = "Open Smart Connection",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // 2. Crown Jewel: Side-Rail Browser Portal & Offline APK Seeder QR
        item {
            val activeQrUrl = if (qrModeApk) apkSeedUrl else portalUrl
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF102028),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("network_browser_portal_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !qrModeApk,
                            onClick = { qrModeApk = false },
                            label = { Text("Browser Side-Rail", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                            leadingIcon = { Icon(Icons.Default.Laptop, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.weight(1f).testTag("network_qr_mode_portal")
                        )
                        FilterChip(
                            selected = qrModeApk,
                            onClick = { qrModeApk = true },
                            label = { Text("Seed APK Offline", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                            leadingIcon = { Icon(Icons.Default.Android, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.weight(1f).testTag("network_qr_mode_apk")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(116.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (hasValidLan) Color.White else Color(0xFF0B141A))
                                .padding(6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (hasValidLan) {
                                QRCodeImage(
                                    content = activeQrUrl,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.WifiOff,
                                        contentDescription = "No Wi-Fi or Hotspot",
                                        tint = Color(0xFFF59E0B),
                                        modifier = Modifier.size(30.dp)
                                    )
                                    Text(
                                        text = "No LAN IP",
                                        color = Color(0xFFF59E0B),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (qrModeApk) "1-Phone Offline APK Seeder" else "Zero-Install Browser Portal",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp
                            )
                            Text(
                                text = if (!hasValidLan) {
                                    "Connect to Wi-Fi or tap No-Router Hotspot below to generate a live browser portal QR."
                                } else if (qrModeApk) {
                                    "Scan on any nearby Android to install AirChat straight from this phone — zero Play Store, zero internet."
                                } else {
                                    "Open on Mac, Windows, Linux, or iPhone. Snap to the left side of your screen for live chat & drag-drop files."
                                },
                                color = WhatsAppSubtleText,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp
                            )
                            Surface(
                                onClick = {
                                    if (hasValidLan) {
                                        copyUrl(if (qrModeApk) "APK Link" else "Portal Link", activeQrUrl)
                                    } else {
                                        Toast.makeText(context, "Connect to Wi-Fi or start Hotspot first", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0B141A),
                                border = BorderStroke(1.dp, Color(0xFF26353E)),
                                modifier = Modifier.fillMaxWidth().testTag("network_copy_portal_url")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (hasValidLan) activeQrUrl else "Connect to Wi-Fi or start Hotspot",
                                        color = if (hasValidLan) Color(0xFF7DD3FC) else WhatsAppSubtleText,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (hasValidLan) {
                                        Spacer(Modifier.width(6.dp))
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy URL", tint = WhatsAppGreen, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Room Passcode Isolation (Shared Wi-Fi Privacy)
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF131C21),
                border = BorderStroke(
                    1.dp,
                    if (intercomState.roomPasscode.isNotBlank()) WhatsAppGreen.copy(alpha = 0.55f) else Color(0xFF23323B)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("network_room_passcode_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(18.dp))
                            Text("Private Room Passcode", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        Text(
                            text = if (intercomState.roomPasscode.isBlank()) "Open LAN" else "Locked",
                            color = if (intercomState.roomPasscode.isBlank()) WhatsAppSubtleText else WhatsAppGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Optional secret code for hostel/office Wi-Fi. Only devices with the same passcode can see, ring, or hear your intercom.",
                        color = WhatsAppSubtleText,
                        fontSize = 11.5.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = passcodeDraft,
                            onValueChange = { passcodeDraft = it.take(16) },
                            placeholder = { Text("e.g. 4829 or team1", fontSize = 12.5.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("network_passcode_input")
                        )
                        Button(
                            onClick = {
                                IntercomEngine.setRoomPasscode(context, passcodeDraft)
                                Toast.makeText(
                                    context,
                                    if (passcodeDraft.isBlank()) "Open LAN channel active" else "Private passcode locked",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(50.dp).testTag("network_passcode_save_btn")
                        ) {
                            Text(if (passcodeDraft.isBlank()) "Open" else "Lock", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 4. Direct Hub IP (Strict Router Bypass) + Offline Hotspot + Battery Keep-Alive
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF131C21),
                border = BorderStroke(1.dp, Color(0xFF23323B)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("network_router_tools_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Strict Router & Offline Controls", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = hubIpDraft,
                            onValueChange = { hubIpDraft = it.take(45) },
                            label = { Text("Direct Peer / Hub IP (optional)", fontSize = 11.5.sp) },
                            placeholder = { Text("192.168.1.24", fontSize = 12.5.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("network_hub_ip_input")
                        )
                        FilledTonalButton(
                            onClick = {
                                IntercomEngine.setManualHubIp(context, hubIpDraft)
                                Toast.makeText(
                                    context,
                                    if (hubIpDraft.isBlank()) "Cleared Direct Hub IP" else "Connecting to $hubIpDraft",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(50.dp).testTag("network_hub_ip_connect_btn")
                        ) {
                            Text("Link", fontWeight = FontWeight.Bold)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onToggleHotspot,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (uiState.isHotspotActive) WhatsAppGreen else Color(0xFF2D3F49)),
                            modifier = Modifier.weight(1f).fillMaxHeight().testTag("network_hotspot_toggle_btn")
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 4.dp)) {
                                Icon(Icons.Default.WifiTethering, contentDescription = null, tint = if (uiState.isHotspotActive) WhatsAppGreen else Color(0xFF9FB4C0), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (uiState.isHotspotActive) "Hotspot ON" else "No-Router Hotspot",
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                try {
                                    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Open Battery Settings -> Set AirChat to Unrestricted", Toast.LENGTH_LONG).show()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (isBatteryUnrestricted) WhatsAppGreen else Color(0xFFF59E0B).copy(alpha = 0.6f)),
                            modifier = Modifier.weight(1f).fillMaxHeight().testTag("network_battery_keepalive_btn")
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 4.dp)) {
                                Icon(
                                    Icons.Default.BatteryChargingFull,
                                    contentDescription = null,
                                    tint = if (isBatteryUnrestricted) WhatsAppGreen else Color(0xFFF59E0B),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (isBatteryUnrestricted) "Keep-Alive OK" else "Battery Keep-Alive",
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Uncompressed Offline File Drop Section
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Offline Files (${sharedFiles.size})",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { sharedFiles = MeshStorageManager.getAllSharedFiles(context) },
                        modifier = Modifier.testTag("network_refresh_files_btn")
                    ) {
                        Text("Refresh", color = Color(0xFF38BDF8), fontSize = 12.sp)
                    }
                    Button(
                        onClick = onShareFileClick,
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.Black),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.testTag("network_share_file_btn")
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Beam File", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        if (sharedFiles.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF131C21),
                    border = BorderStroke(1.dp, Color(0xFF1F2C34)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, tint = WhatsAppSubtleText, modifier = Modifier.size(22.dp))
                        Text(
                            text = "Tap Beam File or drag files into the Browser Side-Rail — streams uncompressed over LAN (1 GB auto-managed cache).",
                            color = WhatsAppSubtleText,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        } else {
            items(sharedFiles.take(20), key = { it.name }) { item ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF131C21),
                    border = BorderStroke(1.dp, Color(0xFF1F2C34)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            MeshStorageManager.findLocalFile(context, item.name)?.let { onShowFileQr(it) }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when {
                                item.isImage -> Icons.Default.Image
                                item.isVideo -> Icons.Default.Movie
                                item.isAudio -> Icons.Default.AudioFile
                                else -> Icons.Default.Description
                            },
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(item.formattedSize, color = WhatsAppSubtleText, fontSize = 11.5.sp)
                        }
                        IconButton(
                            onClick = {
                                MeshStorageManager.findLocalFile(context, item.name)?.let { onShowFileQr(it) }
                            }
                        ) {
                            Icon(Icons.Default.QrCode2, contentDescription = "Share File QR", tint = WhatsAppGreen)
                        }
                    }
                }
            }
        }
    }

    if (showAcapLab) {
        AcapLabSheet(onDismiss = { showAcapLab = false })
    }
}

@Composable
private fun TransportMiniPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF0B141A),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = WhatsAppSubtleText, fontSize = 10.5.sp, maxLines = 1)
                Text(
                    text = value,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
