package com.aetherweb.app.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aetherweb.app.IncomingRoomCall

/**
 * Full-screen incoming call overlay triggered by 1-Tap Direct Room Ringing over local Wi-Fi / Hotspot.
 * Tapping Answer drops the user straight into the caller's HD WebRTC Video/Voice room with zero QR or PIN typing.
 */
@Composable
fun IncomingRoomRingOverlay(
    call: IncomingRoomCall,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "ring_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ring_scale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF071612), Color(0xFF0B141A), Color(0xFF070E13))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(28.dp)
            .testTag("incoming_room_ring_overlay")
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = WhatsAppGreen.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(15.dp))
                    Text(
                        text = if (call.isVideo) "Offline HD Video Call • 0 MB" else "Offline Voice Call • 0 MB",
                        color = WhatsAppGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(126.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(WhatsAppGreen.copy(alpha = 0.16f))
                )
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF132E24)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = call.fromRoom.take(1).uppercase(),
                        color = WhatsAppGreen,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 40.sp
                    )
                }
            }

            Text(
                text = call.fromRoom,
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 28.sp,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Calling directly across local Wi-Fi — no SIM needed",
                color = WhatsAppSubtleText,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = 28.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledIconButton(
                    onClick = onDecline,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color(0xFFEF4444),
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .size(68.dp)
                        .testTag("incoming_ring_decline_btn")
                ) {
                    Icon(Icons.Default.CallEnd, contentDescription = "Decline Call", modifier = Modifier.size(30.dp))
                }
                Text("Decline", color = Color(0xFFFCA5A5), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledIconButton(
                    onClick = onAccept,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = WhatsAppGreen,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .size(68.dp)
                        .testTag("incoming_ring_accept_btn")
                ) {
                    Icon(
                        imageVector = if (call.isVideo) Icons.Default.Videocam else Icons.Default.Call,
                        contentDescription = "Answer Call",
                        modifier = Modifier.size(30.dp)
                    )
                }
                Text("Answer", color = WhatsAppGreen, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
