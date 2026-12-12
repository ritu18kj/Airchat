package com.aetherweb.app.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.http.SslError
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aetherweb.app.*
import com.aetherweb.app.ui.components.WhatsAppGreen
import com.aetherweb.app.ui.components.WhatsAppSubtleText
import java.net.URLEncoder

/**
 * In-App Offline & Long-Distance WebRTC HD Video/Voice Call Screen (Zero Extra Native SDK Bloat).
 *
 * Supports:
 * 1. **1-Tap Direct Room Ringing**: Caller & Callee join the exact same `roomSlug` on `explicitHostIp:8443`
 *    with zero QR/PIN typing (supports both Video & Audio-Only).
 * 2. **Browser-First QR Join**: Any iPhone, Android, or Laptop browser joins the exact same call at
 *    `https://<hostIp>:8443/video` — or downloads a standalone `AirChat-Video-Call.html` for serverless PIN calls!
 * 3. **Long-Distance Serverless P2P**: 6-digit Room PIN SDP exchange over `ntfy.sh` + STUN.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebRtcVideoCallScreen(
    uiState: MeshState,
    initialRoomName: String = "home",
    initialRemoteMode: Boolean = false,
    explicitHostIp: String? = null,
    audioOnly: Boolean = false,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val intercomState by IntercomEngine.state.collectAsStateWithLifecycle()
    var isRemoteMode by remember { mutableStateOf(initialRemoteMode) }
    var roomSlug by remember {
        mutableStateOf(
            if (initialRemoteMode) {
                uiState.webSessionPin.ifBlank { (100000..999999).random().toString() }
            } else {
                initialRoomName.ifBlank { "home" }
            }
        )
    }
    var showQrDialog by remember { mutableStateOf(false) }
    var showRemotePinDialog by remember { mutableStateOf(false) }
    var pinDraft by remember(roomSlug) { mutableStateOf(roomSlug) }

    var hasPermissions by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                (audioOnly || ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        )
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasPermissions = result[Manifest.permission.RECORD_AUDIO] == true
        if (!hasPermissions) {
            Toast.makeText(context, "Camera & Microphone permissions are needed for video calls", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) {
            permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
        MeshNetworkManager.webServerManager?.startServer(8080)
    }

    val handleClose = {
        IntercomEngine.cancelOutgoingCall()
        onClose()
    }

    BackHandler { handleClose() }

    val hostIp = remember(uiState.hotspotIp, explicitHostIp) {
        explicitHostIp?.takeIf { it.isNotBlank() && it != "127.0.0.1" }
            ?: uiState.hotspotIp.takeIf { it.isNotBlank() }
            ?: NetworkUtils.getHotspotIp()?.takeIf { it.isNotBlank() }
            ?: NetworkUtils.getWifiIp()?.takeIf { it.isNotBlank() }
            ?: NetworkUtils.getLocalIpAddress().takeIf { it.isNotBlank() }
            ?: "192.168.43.1"
    }
    val myName = remember(uiState.localUserName, intercomState.roomLabel) {
        intercomState.roomLabel.ifBlank { uiState.localUserName.ifBlank { "Room" } }
    }
    val encodedName = remember(myName) {
        try { URLEncoder.encode(myName, "UTF-8") } catch (_: Exception) { "Room" }
    }
    val relayBase = remember {
        try { URLEncoder.encode(LifelineManager.loadOrInitRelayBaseUrl(context), "UTF-8") } catch (_: Exception) { "https%3A%2F%2Fntfy.sh" }
    }

    // If ringing/answering a peer, connect directly to caller's signaling host; otherwise local/discovered host
    val signalingHost = remember(explicitHostIp, uiState.isHotspotActive, uiState.discoveredHostIp) {
        explicitHostIp?.takeIf { it.isNotBlank() }
            ?: uiState.discoveredHostIp?.takeIf { !uiState.isHotspotActive && it.isNotBlank() }
            ?: "127.0.0.1"
    }

    val activeUrl = remember(isRemoteMode, roomSlug, signalingHost, encodedName, relayBase, audioOnly) {
        val modeParam = if (isRemoteMode) "remote" else "local"
        val audioFlag = if (audioOnly) "&audioOnly=1" else ""
        "https://$signalingHost:${PortalCertManager.HTTPS_PORT}/video?mode=$modeParam&room=$roomSlug&name=$encodedName&relay=$relayBase$audioFlag"
    }

    val guestShareUrl = remember(isRemoteMode, roomSlug, hostIp, audioOnly) {
        val modeParam = if (isRemoteMode) "remote" else "local"
        val audioFlag = if (audioOnly) "&audioOnly=1" else ""
        "https://$hostIp:${PortalCertManager.HTTPS_PORT}/video?mode=$modeParam&room=$roomSlug$audioFlag"
    }

    val downloadBrowserFileUrl = remember(hostIp) {
        "http://$hostIp:8080/download-video-call"
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        color = Color(0xFF070E13)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF131C21))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = handleClose,
                    modifier = Modifier.testTag("webrtc_video_back_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "End Video Call", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    val outgoing = intercomState.outgoingCall
                    Text(
                        text = when {
                            outgoing != null -> outgoing.status
                            isRemoteMode -> "Remote P2P Video #$roomSlug"
                            audioOnly -> "Local Wi-Fi HD Voice"
                            else -> "Local Wi-Fi HD Video"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1
                    )
                    Text(
                        text = if (isRemoteMode) "Serverless 6-Digit PIN • Direct P2P" else "0 MB Data • Works on Chrome, Safari & Laptops",
                        color = WhatsAppGreen,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
                IconButton(
                    onClick = { showQrDialog = true },
                    modifier = Modifier.testTag("webrtc_video_qr_btn")
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = "Share Browser Video QR", tint = Color(0xFF38BDF8))
                }
            }

            // Mode Switcher: Nearby House/Hotel Wi-Fi vs. Long-Distance 6-Digit Room
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F1920))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = {
                        isRemoteMode = false
                        if (roomSlug.all { it.isDigit() }) roomSlug = "home"
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (!isRemoteMode) WhatsAppGreen.copy(alpha = 0.2f) else Color(0xFF1A252C),
                    border = BorderStroke(1.dp, if (!isRemoteMode) WhatsAppGreen else Color(0xFF26353E)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .testTag("webrtc_mode_local")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.Wifi, contentDescription = null, tint = if (!isRemoteMode) WhatsAppGreen else WhatsAppSubtleText, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("House / Local Wi-Fi", color = if (!isRemoteMode) Color.White else WhatsAppSubtleText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Surface(
                    onClick = { showRemotePinDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isRemoteMode) Color(0xFF38BDF8).copy(alpha = 0.2f) else Color(0xFF1A252C),
                    border = BorderStroke(1.dp, if (isRemoteMode) Color(0xFF38BDF8) else Color(0xFF26353E)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .testTag("webrtc_mode_remote")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.Public, contentDescription = null, tint = if (isRemoteMode) Color(0xFF38BDF8) else WhatsAppSubtleText, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (isRemoteMode) "Remote #$roomSlug" else "Long-Distance PIN",
                            color = if (isRemoteMode) Color.White else WhatsAppSubtleText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Embedded Hardware-Accelerated WebRTC Surface
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (hasPermissions) {
                    var webViewRef by remember { mutableStateOf<WebView?>(null) }
                    DisposableEffect(Unit) {
                        onDispose {
                            webViewRef?.apply {
                                loadUrl("about:blank")
                                destroy()
                            }
                        }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                webViewClient = object : WebViewClient() {
                                    @SuppressLint("WebViewClientOnReceivedSslError")
                                    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                        val url = error?.url ?: ""
                                        if (url.startsWith("https://127.0.0.1:") ||
                                            url.startsWith("https://192.168.") ||
                                            url.startsWith("https://10.") ||
                                            url.startsWith("https://172.")
                                        ) {
                                            handler?.proceed()
                                        } else {
                                            handler?.cancel()
                                        }
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onPermissionRequest(request: PermissionRequest?) {
                                        request?.grant(request.resources)
                                    }
                                }
                                webViewRef = this
                                loadUrl(activeUrl)
                            }
                        },
                        update = { wv ->
                            if (wv.url != activeUrl) {
                                wv.loadUrl(activeUrl)
                            }
                        }
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.Videocam, contentDescription = null, tint = WhatsAppGreen, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("Camera & Mic Needed", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Grant camera and microphone access to start offline HD video calls across rooms or browsers.",
                            color = WhatsAppSubtleText,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = {
                                permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen, contentColor = Color.Black)
                        ) {
                            Text("Allow Camera & Mic", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    if (showQrDialog) {
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            containerColor = Color(0xFF131C21),
            title = { Text("Join From Any Browser (No App)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "Scan on any iPhone Safari, Android Chrome, or Laptop browser on the same Wi-Fi. Tap Advanced -> Proceed once for local HTTPS camera/mic.",
                        color = WhatsAppSubtleText,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                    Surface(color = Color.White, shape = RoundedCornerShape(14.dp)) {
                        QRCodeImage(content = guestShareUrl, modifier = Modifier.padding(10.dp).size(185.dp))
                    }
                    Text(
                        guestShareUrl,
                        color = Color(0xFF38BDF8),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("AirChat Video URL", guestShareUrl))
                            Toast.makeText(context, "Browser video link copied!", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Browser Video Link", fontSize = 12.sp)
                    }
                    Text(
                        "Save standalone HTML for laptops: $downloadBrowserFileUrl",
                        color = WhatsAppSubtleText,
                        fontSize = 10.5.sp,
                        textAlign = TextAlign.Center
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrDialog = false }) {
                    Text("Done", color = WhatsAppGreen, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showRemotePinDialog) {
        AlertDialog(
            onDismissRequest = { showRemotePinDialog = false },
            containerColor = Color(0xFF131C21),
            title = { Text("Long-Distance Direct P2P Video", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter the same 6-digit Room PIN on both phones or browsers. Only 2 tiny setup packets cross the bridge; video & audio stream directly peer-to-peer.",
                        color = WhatsAppSubtleText,
                        fontSize = 12.5.sp
                    )
                    OutlinedTextField(
                        value = pinDraft,
                        onValueChange = { pinDraft = it.filter { ch -> ch.isLetterOrDigit() }.take(8) },
                        label = { Text("6-Digit Room PIN") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        roomSlug = pinDraft.ifBlank { (100000..999999).random().toString() }
                        isRemoteMode = true
                        showRemotePinDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color.Black)
                ) {
                    Text("Join Video Room", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemotePinDialog = false }) {
                    Text("Cancel", color = WhatsAppSubtleText)
                }
            }
        )
    }
}
