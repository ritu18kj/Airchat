package com.aetherweb.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aetherweb.app.*
import com.aetherweb.app.ui.components.WhatsAppGreen
import com.aetherweb.app.ui.components.WhatsAppSubtleText

/**
 * 10 kbps Voice + 25 KB Photo Visual Assist Studio.
 *
 * Replaces choppy pixel video calls in dead zones and 1-bar cellular areas:
 * - Zero-permission Android Photo Picker (`PickVisualMedia`) -> ~25 KB WebP snapshot
 * - Built-in MediaCodec AMR-NB 5.9 kbps voice + VAD (~2.5 MB/hr)
 * - 2 kbps live vector ink & laser pointer synced offline (Wi-Fi UDP + `/assist` browser)
 *   or long-distance over 1-bar cellular (6-Digit Room Code).
 */
@Composable
fun VisualAssistScreen(
    uiState: MeshState,
    initialPeerName: String? = null,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val assistState by VisualAssistEngine.state.collectAsStateWithLifecycle()

    var selectedColorHex by remember { mutableStateOf("#00E676") }
    var isLaserTool by remember { mutableStateOf(false) }
    var showShareQrDialog by remember { mutableStateOf(false) }
    var showRoomCodeDialog by remember { mutableStateOf(false) }
    var roomCodeInput by remember {
        mutableStateOf(
            assistState.roomCode.ifBlank {
                uiState.webSessionPin.ifBlank { (100000..999999).random().toString() }
            }
        )
    }

    val activePoints = remember { mutableStateListOf<AssistPoint>() }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

    // Zero-permission Android Photo Picker (Google Play policy compliant)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            VisualAssistEngine.sharePhotoFromUri(context, uri)
        }
    }

    // 1-Tap Camera Snap (zero storage permission — writes to app cacheDir via FileProvider)
    var pendingCameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val cameraSnapLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            VisualAssistEngine.sharePhotoFromUri(context, uri)
        }
    }

    fun launchOneTapCamera() {
        try {
            val photoFile = java.io.File(context.cacheDir, "assist_snap_${System.currentTimeMillis()}.jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photoFile
            )
            pendingCameraUri = uri
            cameraSnapLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(context, "Camera unavailable: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchOneTapCamera()
        } else {
            Toast.makeText(context, "Camera permission is needed to snap a photo", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestSnapPhoto() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) launchOneTapCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            VisualAssistEngine.setMicEnabled(true)
        } else {
            Toast.makeText(context, "Microphone permission is needed for 10 kbps voice", Toast.LENGTH_SHORT).show()
        }
    }

    // Start local offline session automatically on entry if not already active
    LaunchedEffect(Unit) {
        if (!VisualAssistEngine.state.value.isActive) {
            VisualAssistEngine.startSession(
                mode = AssistTransportMode.LOCAL_OFFLINE,
                roomCode = roomCodeInput
            )
        }
    }

    BackHandler {
        VisualAssistEngine.stopMic()
        onClose()
    }

    val hostIp = remember(uiState.hotspotIp) {
        uiState.hotspotIp.takeIf { it.isNotBlank() }
            ?: NetworkUtils.getHotspotIp()?.takeIf { it.isNotBlank() }
            ?: NetworkUtils.getLocalIpAddress()?.takeIf { it.isNotBlank() }
            ?: "192.168.43.1"
    }
    val assistPortalUrl = "http://$hostIp:8080/assist"

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        color = Color(0xFF0B141B)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF131C21))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        VisualAssistEngine.stopMic()
                        onClose()
                    },
                    modifier = Modifier.testTag("visual_assist_back_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (!initialPeerName.isNullOrBlank()) "Visual Assist • $initialPeerName" else "10 kbps Visual Assist",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1
                    )
                    val rateText = String.format("%.1f kbps", assistState.liveKbps)
                    val photoText = if (assistState.photoSizeKb > 0) "Photo ${assistState.photoSizeKb} KB" else "No photo yet"
                    val viewersText = if (assistState.connectedWebViewers > 0) " • ${assistState.connectedWebViewers} web" else ""
                    Text(
                        text = "$rateText • $photoText • ${assistState.codecLabel}$viewersText",
                        color = WhatsAppGreen,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }

                IconButton(
                    onClick = { showShareQrDialog = true },
                    modifier = Modifier.testTag("visual_assist_qr_btn")
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = "Browser Portal QR", tint = Color(0xFF38BDF8))
                }
            }

            // Dual Transport Bar: Offline Wi-Fi / Browser vs. 1-Bar Global Room
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F1920))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isLocal = assistState.transportMode == AssistTransportMode.LOCAL_OFFLINE
                Surface(
                    onClick = {
                        VisualAssistEngine.startSession(AssistTransportMode.LOCAL_OFFLINE, roomCodeInput)
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isLocal) WhatsAppGreen.copy(alpha = 0.18f) else Color(0xFF1A252C),
                    border = BorderStroke(1.dp, if (isLocal) WhatsAppGreen else Color(0xFF26353E)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .testTag("assist_mode_local")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.WifiTethering, contentDescription = null, tint = if (isLocal) WhatsAppGreen else WhatsAppSubtleText, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Offline Wi-Fi / Web",
                            color = if (isLocal) Color.White else WhatsAppSubtleText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                Surface(
                    onClick = { showRoomCodeDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    color = if (!isLocal) Color(0xFF38BDF8).copy(alpha = 0.18f) else Color(0xFF1A252C),
                    border = BorderStroke(1.dp, if (!isLocal) Color(0xFF38BDF8) else Color(0xFF26353E)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .testTag("assist_mode_global")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.SignalCellularAlt, contentDescription = null, tint = if (!isLocal) Color(0xFF38BDF8) else WhatsAppSubtleText, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (!isLocal) "1-Bar #${assistState.roomCode}" else "1-Bar Global Room",
                            color = if (!isLocal) Color.White else WhatsAppSubtleText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            // Main Interactive Photo + Live Vector Ink Canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF070E13))
                    .border(1.dp, Color(0xFF1F2C34), RoundedCornerShape(18.dp))
                    .onSizeChanged { canvasSize = it },
                contentAlignment = Alignment.Center
            ) {
                val bmp = assistState.photoBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Shared Visual Assist Photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(28.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(WhatsAppGreen.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.AddAPhoto, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(30.dp))
                        }
                        Text(
                            text = "Snap or Pick a 25 KB Photo",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = "Instead of freezing video on weak signal, send one sharp photo (~25 KB) and circle the exact wire, form, or map live while talking at 10 kbps.",
                            color = WhatsAppSubtleText,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("visual_assist_empty_pick_photo")
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Choose Photo", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Interactive Vector Ink & Laser Overlay
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(selectedColorHex, isLaserTool) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    val nx = (offset.x / canvasSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val ny = (offset.y / canvasSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    if (isLaserTool) {
                                        VisualAssistEngine.sendLaser(nx, ny, true)
                                    } else {
                                        activePoints.clear()
                                        activePoints.add(AssistPoint(nx, ny))
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val pos = change.position
                                    val nx = (pos.x / canvasSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val ny = (pos.y / canvasSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    if (isLaserTool) {
                                        VisualAssistEngine.sendLaser(nx, ny, true)
                                    } else {
                                        activePoints.add(AssistPoint(nx, ny))
                                    }
                                },
                                onDragEnd = {
                                    if (isLaserTool) {
                                        VisualAssistEngine.sendLaser(0f, 0f, false)
                                    } else if (activePoints.isNotEmpty()) {
                                        VisualAssistEngine.sendLocalStroke(
                                            AssistStroke(
                                                colorHex = selectedColorHex,
                                                strokeWidthNorm = 0.008f,
                                                points = activePoints.toList()
                                            )
                                        )
                                        activePoints.clear()
                                    }
                                },
                                onDragCancel = {
                                    activePoints.clear()
                                }
                            )
                        }
                ) {
                    val w = size.width.coerceAtLeast(1f)
                    val h = size.height.coerceAtLeast(1f)
                    val minDim = minOf(w, h)

                    val allStrokes = if (activePoints.isNotEmpty()) {
                        assistState.strokes + AssistStroke(
                            id = "draft",
                            colorHex = selectedColorHex,
                            strokeWidthNorm = 0.008f,
                            points = activePoints.toList()
                        )
                    } else {
                        assistState.strokes
                    }

                    allStrokes.forEach { stroke ->
                        if (stroke.points.isEmpty()) return@forEach
                        val strokeColor = parseHexColorSafe(stroke.colorHex)
                        val strokePx = (stroke.strokeWidthNorm * minDim).coerceAtLeast(5f)
                        if (stroke.points.size == 1) {
                            val p = stroke.points.first()
                            drawCircle(
                                color = strokeColor,
                                radius = strokePx / 2f,
                                center = Offset(p.x * w, p.y * h)
                            )
                        } else {
                            val path = Path().apply {
                                val first = stroke.points.first()
                                moveTo(first.x * w, first.y * h)
                                for (i in 1 until stroke.points.size) {
                                    val pt = stroke.points[i]
                                    lineTo(pt.x * w, pt.y * h)
                                }
                            }
                            drawPath(
                                path = path,
                                color = strokeColor,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }

                    // Remote laser pointer
                    assistState.remoteLaser?.let { laser ->
                        val center = Offset(laser.x * w, laser.y * h)
                        drawCircle(color = Color(0xFFFF5252).copy(alpha = 0.30f), radius = 26f, center = center)
                        drawCircle(color = Color(0xFFFF5252), radius = 10f, center = center)
                    }
                }

                // Live voice activity badge overlay (top-left of canvas)
                if (assistState.isSpeaking || assistState.isRemoteSpeaking) {
                    Surface(
                        color = Color(0xCC0F2E22),
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, WhatsAppGreen.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.GraphicEq, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(15.dp))
                            Text(
                                text = if (assistState.isRemoteSpeaking) "Peer speaking (5.9 kbps)" else "Mic active (5.9 kbps)",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Bottom Studio Controls: Swatches + Pen/Laser + Undo/Clear + Photo + Mic
            Surface(
                color = Color(0xFF131C21),
                border = BorderStroke(1.dp, Color(0xFF1F2C34)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Row 1: Ink Swatches & Canvas Tools
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("#00E676", "#FF5252", "#FFCA28", "#38BDF8").forEach { hex ->
                                val selected = !isLaserTool && selectedColorHex == hex
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(parseHexColorSafe(hex))
                                        .border(
                                            width = if (selected) 2.5.dp else 1.dp,
                                            color = if (selected) Color.White else Color.Transparent,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            isLaserTool = false
                                            selectedColorHex = hex
                                        }
                                )
                            }
                            Surface(
                                onClick = { isLaserTool = !isLaserTool },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isLaserTool) Color(0xFFFF5252).copy(alpha = 0.25f) else Color(0xFF1F2C34),
                                border = BorderStroke(1.dp, if (isLaserTool) Color(0xFFFF5252) else Color(0xFF2B3B45))
                            ) {
                                Text(
                                    text = "Laser",
                                    color = if (isLaserTool) Color(0xFFFF8A80) else Color(0xFFD1D7DB),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(
                                onClick = { VisualAssistEngine.undoLastStroke() },
                                modifier = Modifier.size(40.dp).testTag("assist_undo_btn")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo Stroke", tint = Color(0xFFD1D7DB))
                            }
                            IconButton(
                                onClick = { VisualAssistEngine.clearAllStrokes() },
                                modifier = Modifier.size(40.dp).testTag("assist_clear_btn")
                            ) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = "Clear Markup", tint = Color(0xFFD1D7DB))
                            }
                        }
                    }

                    // Row 2: Primary Actions (1-Tap Snap + Gallery + 10 kbps Voice Mic + End)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { requestSnapPhoto() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("assist_snap_photo_btn")
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = "Snap Photo", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Snap", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        }

                        IconButton(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1F2C34))
                                .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .testTag("assist_pick_photo_btn")
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = "Pick Gallery Photo", tint = Color(0xFF38BDF8))
                        }

                        Button(
                            onClick = {
                                if (assistState.isMicEnabled) {
                                    VisualAssistEngine.setMicEnabled(false)
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        VisualAssistEngine.setMicEnabled(true)
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (assistState.isMicEnabled) WhatsAppGreen else Color(0xFF1F2C34),
                                contentColor = if (assistState.isMicEnabled) Color.Black else Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("assist_mic_toggle_btn")
                        ) {
                            Icon(
                                if (assistState.isMicEnabled) Icons.Default.Mic else Icons.Default.MicOff,
                                contentDescription = "Toggle 10 kbps Voice",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (assistState.isMicEnabled) "Voice ON" else "Talk (10k)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1
                            )
                        }

                        IconButton(
                            onClick = {
                                VisualAssistEngine.stopSession(preservePhoto = false)
                                onClose()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFFB71C1C))
                                .testTag("assist_end_btn")
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = "End Visual Assist", tint = Color.White)
                        }
                    }
                }
            }
        }
    }

    // Dialog 1: Zero-Install Browser Portal QR (/assist)
    if (showShareQrDialog) {
        AlertDialog(
            onDismissRequest = { showShareQrDialog = false },
            containerColor = Color(0xFF131C21),
            title = {
                Text("Zero-Install Browser Assist", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Any nearby phone or laptop on your AirChat Wi-Fi can scan this QR to see the 25 KB photo, hear live voice, and draw back — no app install needed.",
                        color = WhatsAppSubtleText,
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center
                    )
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        QRCodeImage(
                            content = assistPortalUrl,
                            modifier = Modifier
                                .padding(10.dp)
                                .size(190.dp)
                        )
                    }
                    Text(
                        text = assistPortalUrl,
                        color = Color(0xFF38BDF8),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showShareQrDialog = false }) {
                    Text("Done", color = WhatsAppGreen, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // Dialog 2: 1-Bar Global Room Code Switcher
    if (showRoomCodeDialog) {
        AlertDialog(
            onDismissRequest = { showRoomCodeDialog = false },
            containerColor = Color(0xFF131C21),
            title = {
                Text("1-Bar Global Visual Assist", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter the same 6-digit Room Code on both phones to talk at 10 kbps and share 25 KB photo markups over weak 1-bar cellular where normal video calls freeze.",
                        color = WhatsAppSubtleText,
                        fontSize = 12.5.sp
                    )
                    OutlinedTextField(
                        value = roomCodeInput,
                        onValueChange = { roomCodeInput = it.filter { ch -> ch.isDigit() }.take(6) },
                        label = { Text("6-Digit Room Code") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("assist_room_code_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val code = roomCodeInput.ifBlank { (100000..999999).random().toString() }
                        roomCodeInput = code
                        VisualAssistEngine.startSession(AssistTransportMode.GLOBAL_LOW_BAR, code)
                        showRoomCodeDialog = false
                        Toast.makeText(context, "Joined 1-Bar Visual Assist #$code", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color.Black)
                ) {
                    Text("Connect Room", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRoomCodeDialog = false }) {
                    Text("Cancel", color = WhatsAppSubtleText)
                }
            }
        )
    }
}

private fun parseHexColorSafe(hex: String): Color {
    return try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (_: Exception) {
        Color(0xFF00E676)
    }
}
