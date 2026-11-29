package com.aetherweb.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aetherweb.app.MeshState

@Composable
fun LaptopConnectionTab(
    uiState: MeshState,
    wifiIp: String?,
    hotspotIp: String?,
    resolvedIp: String,
    clipboard: ClipboardManager,
    context: Context,
    onStartHotspot: () -> Unit,
    onConnectToPeerIp: (String) -> Unit = {}
) {
    val emeraldGreen = Color(0xFF25D366)
    val skyBlue = Color(0xFF38BDF8)
    var manualPeerIp by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "💻 Laptop, PC & APK Bridge",
            style = MaterialTheme.typography.titleLarge,
            color = emeraldGreen,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            "Connect your Laptop via Web Browser OR link a Laptop Android Emulator directly to your Phone APK.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        Spacer(Modifier.height(8.dp))

        // METHOD 0: DIRECT APK-TO-APK IP BRIDGE (FOR SAMSUNG GALAXY BOOK 5 / EMULATOR <-> PHONE APK)
        Card(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF132229)),
            border = BorderStroke(1.dp, skyBlue.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Devices, contentDescription = null, tint = skyBlue)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("APK ↔ APK Direct IP Connect (Laptop / LAN)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall, color = Color.White)
                        Text("Test Phone APK ↔ Laptop APK (Calls, Video, Radar, Chat)", style = MaterialTheme.typography.labelSmall, color = skyBlue)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val myCurrentIp = wifiIp ?: hotspotIp ?: resolvedIp
                Text(
                    "• This Device IP: $myCurrentIp (Port 8888)\n• Enter the other APK device's IP address below to link both APKs directly over Wi-Fi / Hotspot:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = manualPeerIp,
                        onValueChange = { manualPeerIp = it.trim() },
                        placeholder = { Text("e.g. 192.168.1.45 or 192.168.43.1", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (manualPeerIp.isNotBlank()) {
                                onConnectToPeerIp(manualPeerIp)
                                Toast.makeText(context, "Linking APK to $manualPeerIp:8888...", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = manualPeerIp.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = emeraldGreen)
                    ) {
                        Text("Link APK", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Web Server Status Indicator
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF00E676).copy(alpha = 0.12f),
            border = BorderStroke(1.dp, Color(0xFF00E676)),
            modifier = Modifier.padding(vertical = 4.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "🟢 Web Server Active on Port 8080 • Zero-Install Browser Portal",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF00E676),
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // METHOD 1: SAME WI-FI NETWORK (KEEP INTERNET ACTIVE + LEFT-EDGE DROP TILE)
        Card(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            border = BorderStroke(1.dp, emeraldGreen.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = emeraldGreen)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Method 1: Same-Wi-Fi Direct LAN (Keep Internet Active)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                        Text("Stay on your normal Wi-Fi for browsing & AI • No Hotspot or password needed", style = MaterialTheme.typography.labelSmall, color = emeraldGreen)
                    }
                }

                Spacer(Modifier.height(10.dp))
                val targetWifiIp = wifiIp ?: resolvedIp
                val wifiUrl = "http://$targetWifiIp:8080"
                val dockUrl = "http://$targetWifiIp:8080/desktop-dock"

                Text(
                    "1. Keep BOTH your Laptop and Phone connected to your normal Home/Office Wi-Fi (100% Internet stays active).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "2. Open the Left-Edge Drag & Drop Tile (or download it once to your desktop — it auto-discovers your phone's daily IP using your 6-digit PIN ${uiState.webSessionPin}):",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, skyBlue.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "⚡ Left-Edge Drop Tile (Drag Files & Sync Clipboard):",
                            style = MaterialTheme.typography.labelSmall,
                            color = skyBlue,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = dockUrl,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            clipboard.setPrimaryClip(ClipData.newPlainText("AirChat Left-Edge Drop Tile", dockUrl))
                            Toast.makeText(context, "Left-Edge Drop Tile URL copied!", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = skyBlue),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.Black)
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Dock URL", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(dockUrl))
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                Toast.makeText(context, "Could not open browser", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Open Drop Tile")
                    }
                }

                Spacer(Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, emeraldGreen.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "💬 Full Browser Chat & Voice Portal:",
                            style = MaterialTheme.typography.labelSmall,
                            color = emeraldGreen,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = wifiUrl,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            color = emeraldGreen
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            clipboard.setPrimaryClip(ClipData.newPlainText("Laptop WebChat URL", wifiUrl))
                            Toast.makeText(context, "URL Copied to clipboard!", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Portal URL")
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(wifiUrl))
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                Toast.makeText(context, "Could not open browser", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Test Portal")
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // METHOD 2: FIELD MESH HOTSPOT (FOR OUTDOOR / NO ROUTER)
        Card(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Language, contentDescription = null, tint = skyBlue)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Method 2: Phone Mesh Hotspot", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (uiState.isHotspotActive) "🟢 Hotspot is Active" else "⚪ Hotspot is Off",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (uiState.isHotspotActive) emeraldGreen else Color.Gray
                            )
                        }
                    }
                    if (!uiState.isHotspotActive) {
                        FilledTonalButton(
                            onClick = onStartHotspot,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Start Hotspot", fontWeight = FontWeight.Bold, color = emeraldGreen, fontSize = 12.sp)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                if (uiState.isHotspotActive) {
                    Text("1. On your laptop Wi-Fi settings, connect to:", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Network (SSID):", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                            Text(uiState.hotspotSsid, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setPrimaryClip(ClipData.newPlainText("SSID", uiState.hotspotSsid))
                                Toast.makeText(context, "SSID Copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.height(34.dp)
                        ) { Text("Copy SSID", style = MaterialTheme.typography.labelSmall) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Password:", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                            Text(uiState.hotspotPassword, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setPrimaryClip(ClipData.newPlainText("Password", uiState.hotspotPassword))
                                Toast.makeText(context, "Password Copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.height(34.dp)
                        ) { Text("Copy Pwd", style = MaterialTheme.typography.labelSmall) }
                    }
                    Spacer(Modifier.height(10.dp))
                    val hotspotUrl = "http://${hotspotIp ?: uiState.hotspotIp.ifEmpty { "192.168.43.1" }}:8080"
                    Text("2. Once connected, open your laptop browser to:", style = MaterialTheme.typography.bodySmall)
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Text(hotspotUrl, color = emeraldGreen, fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp))
                    }
                } else {
                    Text(
                        "When away from Wi-Fi routers, tap 'Start Hotspot' to broadcast your offline mesh network for laptops and iPhones.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
            }
        }
    }
}
