package com.aetherweb.app

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

data class RadarNode(
    val id: String,
    val name: String,
    val distanceMeters: Double,
    val bearingDegrees: Double,
    val xPos: Float,
    val yPos: Float,
    val isWebPeer: Boolean = false,
    val hasRealGps: Boolean = false,
    val transportLabel: String = "Wi-Fi / BLE Mesh"
)

/**
 * Tactical Sweeping Neon Mesh Radar:
 * 1. Continuous trailing phosphor beam with 360-degree sweep.
 * 2. Concentric distance rings (25m, 50m, 100m, 150m) and cardinal markers (N, E, S, W).
 * 3. Pulsing node blips distinguishing Android APK Peers (Green) vs. Web Browser Guests (Cyan).
 * 4. Interactive quick-action drawers (Audio/Video/1-on-1 DM for APK Peers; 1-on-1 DM for Web Guests).
 */
@Composable
fun RadarView(
    userLocations: Map<String, LocationMessage>,
    myId: String,
    knownUserNames: Map<String, String> = emptyMap(),
    connectedNodes: List<MeshNode> = emptyList(),
    webClients: List<String> = emptyList(),
    isEcoMode: Boolean = false,
    onToggleEco: (Boolean) -> Unit = {},
    onRefreshLocation: () -> Unit = {},
    onNodeAction: (nodeId: String, nodeName: String, action: String) -> Unit = { _, _, _ -> }
) {
    val myLocation = userLocations[myId]
    var selectedNode by remember { mutableStateOf<RadarNode?>(null) }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF060D13))) {
        val infiniteTransition = rememberInfiniteTransition(label = "RadarSweep")
        val rotation by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(if (isEcoMode) 6000 else 3000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "RadarRotation"
        )

        val pulseAnimation by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "RadarPulse"
        )

        val maxDistanceMeters = 150.0
        val presenceSnapshot = PresenceManager.snapshot()
        val detectedNodes = remember(userLocations, myLocation, connectedNodes, knownUserNames, webClients, presenceSnapshot) {
            val result = mutableListOf<RadarNode>()
            val seenIds = mutableSetOf(myId)

            // 1. APK Peers with GPS coordinates
            userLocations.forEach { (id, loc) ->
                if (id != myId && seenIds.add(id)) {
                    val hasValidGps = myLocation != null &&
                        (myLocation.lat != 0.0 || myLocation.lng != 0.0) &&
                        (loc.lat != 0.0 || loc.lng != 0.0)
                    val dist = if (hasValidGps) {
                        haversine(myLocation!!.lat, myLocation.lng, loc.lat, loc.lng).coerceIn(5.0, maxDistanceMeters)
                    } else {
                        35.0 + (kotlin.math.abs(id.hashCode()) % 55)
                    }
                    val bear = if (hasValidGps) {
                        bearing(myLocation!!.lat, myLocation.lng, loc.lat, loc.lng)
                    } else {
                        (kotlin.math.abs(id.hashCode() * 37) % 360).toDouble()
                    }
                    val fallbackName = if (loc.name.isNotBlank()) loc.name else "APK Peer ${id.take(4)}"
                    val nodeName = knownUserNames[id] ?: fallbackName
                    result.add(
                        RadarNode(
                            id = id,
                            name = nodeName,
                            distanceMeters = dist,
                            bearingDegrees = bear,
                            xPos = 0f,
                            yPos = 0f,
                            isWebPeer = false,
                            hasRealGps = hasValidGps,
                            transportLabel = if (hasValidGps) "Live GPS + Mesh" else "Mesh Peer (No GPS lock)"
                        )
                    )
                }
            }

            // 2. Active Wi-Fi / BLE Connected APK Nodes without GPS lock
            connectedNodes.forEachIndexed { idx, node ->
                val nodeId = node.id
                if (nodeId != myId && seenIds.add(nodeId)) {
                    val nodeName = knownUserNames[nodeId] ?: node.name.ifBlank { "APK Peer (${nodeId.take(6)})" }
                    val ringRadius = 40.0 + ((idx % 3) * 22.0)
                    val bear = ((idx * 72 + kotlin.math.abs(nodeId.hashCode())) % 360).toDouble()
                    result.add(
                        RadarNode(
                            id = nodeId,
                            name = nodeName,
                            distanceMeters = ringRadius,
                            bearingDegrees = bear,
                            xPos = 0f,
                            yPos = 0f,
                            isWebPeer = false,
                            hasRealGps = false,
                            transportLabel = "Direct Wi-Fi / BLE Link (No GPS)"
                        )
                    )
                }
            }

            // 3. BLE Presence APK Peers
            presenceSnapshot.forEachIndexed { idx, peer ->
                val peerId = peer.peerId
                if (peerId.isNotBlank() && peerId != myId && seenIds.add(peerId)) {
                    val ringRadius = 45.0 + ((idx % 3) * 20.0)
                    val bear = ((idx * 65 + kotlin.math.abs(peerId.hashCode())) % 360).toDouble()
                    val name = peer.nickname.ifBlank { knownUserNames[peerId] ?: "BLE Peer (${peerId.take(4)})" }
                    result.add(
                        RadarNode(
                            id = peerId,
                            name = name,
                            distanceMeters = ringRadius,
                            bearingDegrees = bear,
                            xPos = 0f,
                            yPos = 0f,
                            isWebPeer = false,
                            hasRealGps = false,
                            transportLabel = "Bluetooth LE Nearby (No GPS)"
                        )
                    )
                }
            }

            // 4. Active Web Portal Browser Guests (Explicitly marked as Web Guests — Chat/DM & Walkie only)
            webClients.forEachIndexed { idx, ip ->
                val webId = "web_$ip"
                if (seenIds.add(webId)) {
                    val ringRadius = 30.0 + ((idx % 3) * 18.0)
                    val bear = ((idx * 90 + 45) % 360).toDouble()
                    val guestName = knownUserNames[webId] ?: knownUserNames[ip] ?: "Web Guest ($ip)"
                    result.add(
                        RadarNode(
                            id = webId,
                            name = guestName,
                            distanceMeters = ringRadius,
                            bearingDegrees = bear,
                            xPos = 0f,
                            yPos = 0f,
                            isWebPeer = true,
                            hasRealGps = false,
                            transportLabel = "Web Browser Portal ($ip) • Local Wi-Fi"
                        )
                    )
                }
            }

            // 5. Known Mesh Users discovered in session
            knownUserNames.forEach { (id, name) ->
                if (id != myId && !id.startsWith("web_") && seenIds.add(id)) {
                    val ringRadius = 55.0 + (kotlin.math.abs(id.hashCode()) % 45)
                    val bear = (kotlin.math.abs(id.hashCode() * 53) % 360).toDouble()
                    val isWeb = name.contains("Web", ignoreCase = true) || id == "web_client"
                    result.add(
                        RadarNode(
                            id = id,
                            name = name,
                            distanceMeters = ringRadius,
                            bearingDegrees = bear,
                            xPos = 0f,
                            yPos = 0f,
                            isWebPeer = isWeb,
                            hasRealGps = false,
                            transportLabel = if (isWeb) "Web Browser Guest • Local Wi-Fi" else "Mesh Session Peer (No GPS)"
                        )
                    )
                }
            }

            result
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = constraints.maxHeight.toFloat()
            val center = Offset(widthPx / 2, heightPx / 2)
            val maxRadius = (widthPx / 2.15f).coerceAtMost(heightPx / 2.35f)

            Canvas(modifier = Modifier.fillMaxSize()) {
                // Outer pulsing perimeter aura
                drawCircle(
                    color = Color(0xFF10B981).copy(alpha = 0.12f * (1f - pulseAnimation)),
                    radius = maxRadius + (pulseAnimation * 50f),
                    center = center
                )

                // Concentric range rings
                val rings = listOf(0.16f, 0.33f, 0.66f, 1.0f)
                rings.forEachIndexed { idx, frac ->
                    val ringR = maxRadius * frac
                    drawCircle(
                        color = Color(0xFF1E293B).copy(alpha = 0.8f),
                        radius = ringR,
                        center = center,
                        style = Stroke(width = if (idx == rings.lastIndex) 2f else 1f)
                    )
                }

                // Crosshairs
                drawLine(
                    color = Color(0xFF1E293B),
                    start = Offset(center.x, center.y - maxRadius),
                    end = Offset(center.x, center.y + maxRadius),
                    strokeWidth = 1.2f
                )
                drawLine(
                    color = Color(0xFF1E293B),
                    start = Offset(center.x - maxRadius, center.y),
                    end = Offset(center.x + maxRadius, center.y),
                    strokeWidth = 1.2f
                )

                // Sweeping neon beam with phosphor trailing glow
                rotate(degrees = rotation, pivot = center) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0xFF10B981).copy(alpha = 0.04f),
                                Color(0xFF10B981).copy(alpha = 0.5f)
                            ),
                            center = center
                        ),
                        startAngle = -90f,
                        sweepAngle = 90f,
                        useCenter = true,
                        topLeft = Offset(center.x - maxRadius, center.y - maxRadius),
                        size = Size(maxRadius * 2, maxRadius * 2)
                    )
                    // High-intensity front sweep ray
                    drawLine(
                        color = Color(0xFF34D399),
                        start = center,
                        end = Offset(center.x, center.y - maxRadius),
                        strokeWidth = 3f
                    )
                }

                // Local Device Center Beacon
                drawCircle(color = Color(0xFF10B981).copy(alpha = 0.25f), radius = 24f, center = center)
                drawCircle(color = Color(0xFF10B981), radius = 9f, center = center)
                drawCircle(color = Color.White, radius = 4f, center = center)
            }

            val density = androidx.compose.ui.platform.LocalDensity.current

            // CARDINAL DIRECTION MARKERS (N, E, S, W)
            Text(
                "N",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF10B981),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = with(density) { -(maxRadius + 18f).toDp() })
            )
            Text(
                "S",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF64748B),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = with(density) { (maxRadius + 18f).toDp() })
            )
            Text(
                "W",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF64748B),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(x = with(density) { -(maxRadius + 18f).toDp() })
            )
            Text(
                "E",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF64748B),
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(x = with(density) { (maxRadius + 18f).toDp() })
            )

            // INTERACTIVE DETECTED NODE BLIPS
            detectedNodes.forEach { node ->
                val clampedDist = node.distanceMeters.coerceAtMost(maxDistanceMeters)
                val radiusPx = (clampedDist / maxDistanceMeters) * maxRadius
                val angleRad = Math.toRadians(node.bearingDegrees - 90).toFloat()
                val x: Float = center.x + (radiusPx * cos(angleRad.toDouble())).toFloat()
                val y: Float = center.y + (radiusPx * sin(angleRad.toDouble())).toFloat()

                val xDp = with(density) { x.toDp() } - 24.dp
                val yDp = with(density) { y.toDp() } - 24.dp

                val blipAngle = (node.bearingDegrees + 360) % 360
                val currentAngle = (rotation + 360) % 360
                val diff = (currentAngle - blipAngle + 360) % 360
                val isSwept = diff < 80
                val blipColor = if (node.isWebPeer) Color(0xFF38BDF8) else Color(0xFF25D366)

                Column(
                    modifier = Modifier
                        .offset(x = xDp, y = yDp)
                        .clickable {
                            selectedNode = node.copy(xPos = x, yPos = y)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSwept) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(blipColor.copy(alpha = 0.35f))
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(blipColor)
                                .border(2.dp, Color.White, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (node.isWebPeer) "W" else "A",
                                color = Color.Black,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                    Surface(
                        color = Color(0xCC0F172A),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (node.isWebPeer) "🌐 ${node.name.take(10)}" else "📱 ${node.name.take(10)}",
                            color = blipColor,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        }

        // TOP TACTICAL HEADER + LEGEND
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xD90F172A),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1E293B))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.size(8.dp).background(Color(0xFF10B981), CircleShape))
                    Text(
                        "MESH RADAR • TAP PEER FOR 1-ON-1 DM",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontSize = 11.sp,
                        letterSpacing = 0.5.sp
                    )
                    Text("•", color = Color.Gray)
                    Text(
                        "${detectedNodes.size} Peer${if (detectedNodes.size == 1) "" else "s"}",
                        color = Color(0xFF10B981),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(modifier = Modifier.size(8.dp).background(Color(0xFF25D366), CircleShape))
                    Text("📱 APK Peer (Calls + DM)", color = Color(0xFF94A3B8), fontSize = 10.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(modifier = Modifier.size(8.dp).background(Color(0xFF38BDF8), CircleShape))
                    Text("🌐 Web Guest (DM + Walkie)", color = Color(0xFF94A3B8), fontSize = 10.sp)
                }
            }
        }

        // BOTTOM PEER ACTION DRAWER
        selectedNode?.let { node ->
            val accentColor = if (node.isWebPeer) Color(0xFF38BDF8) else Color(0xFF10B981)
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xF20F172A)),
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, accentColor.copy(alpha = 0.6f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(accentColor.copy(alpha = 0.2f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (node.isWebPeer) "🌐" else "📱",
                                    fontSize = 18.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(node.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White)
                                    Surface(
                                        color = accentColor.copy(alpha = 0.2f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = if (node.isWebPeer) "WEB GUEST" else "APK PEER",
                                            color = accentColor,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = if (node.hasRealGps) {
                                        "📍 Real GPS Distance: ${node.distanceMeters.toInt()}m • Bearing: ${node.bearingDegrees.toInt()}°"
                                    } else {
                                        node.transportLabel
                                    },
                                    fontSize = 11.sp,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                        }

                        IconButton(onClick = { selectedNode = null }) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.LightGray)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (node.isWebPeer) {
                        Text(
                            text = "ℹ️ Web browser users support 1-on-1 Direct Chat & Walkie-Talkie. Live Audio/Video calls require the Android APK.",
                            fontSize = 11.sp,
                            color = Color(0xFF38BDF8),
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                        Button(
                            onClick = { onNodeAction(node.id, node.name, "chat"); selectedNode = null },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Forum, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open 1-on-1 Direct Message (DM)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onNodeAction(node.id, node.name, "call"); selectedNode = null },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Call, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Call", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }

                            Button(
                                onClick = { onNodeAction(node.id, node.name, "video"); selectedNode = null },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Videocam, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Video", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }

                            Button(
                                onClick = { onNodeAction(node.id, node.name, "chat"); selectedNode = null },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
                                modifier = Modifier.weight(1.2f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Forum, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("1-1 DM", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371000.0 // Earth radius in meters
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
    val c = 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
    return r * c
}

private fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val deltaLambda = Math.toRadians(lon2 - lon1)
    val y = sin(deltaLambda) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(deltaLambda)
    val theta = kotlin.math.atan2(y, x)
    return (Math.toDegrees(theta) + 360) % 360
}
