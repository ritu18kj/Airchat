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
import kotlinx.coroutines.launch
import java.net.URLEncoder

/**
 * In-App Pure Local-First WebRTC HD Video/Voice Call Screen (Zero Extra Native SDK Bloat).
 *
 * Supports:
 * 1. **1-Tap Direct Room Ringing**: Caller & Callee join the exact same `roomSlug` on `explicitHostIp:8443`
 *    with zero QR/PIN typing (supports both Video & Audio-Only).
 * 2. **Browser-First QR Join**: Any iPhone, Android, or Laptop browser on the same Wi-Fi/Hotspot joins
 *    the exact same call at `https://<hostIp>:8443/video`.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebRtcVideoCallScreen(
    uiState: MeshState,
    initialRoomName: String = "airchat",
    initialRemoteMode: Boolean = false,
    explicitHostIp: String? = null,
    audioOnly: Boolean = false,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val intercomState by IntercomEngine.state.collectAsStateWithLifecycle()
    var roomSlug by remember {
        mutableStateOf(initialRoomName.ifBlank { "airchat" })
    }
    var showQrDialog by remember { mutableStateOf(false) }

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
    // If ringing/answering a peer, connect directly to caller's signaling host; otherwise local/discovered host
    val signalingHost = remember(explicitHostIp, uiState.isHotspotActive, uiState.discoveredHostIp) {
        explicitHostIp?.takeIf { it.isNotBlank() }
            ?: uiState.discoveredHostIp?.takeIf { !uiState.isHotspotActive && it.isNotBlank() }
            ?: "127.0.0.1"
    }

    val activeUrl = remember(roomSlug, signalingHost, encodedName, audioOnly) {
        val audioFlag = if (audioOnly) "&audioOnly=1" else ""
        "https://$signalingHost:${PortalCertManager.HTTPS_PORT}/video?mode=local&room=$roomSlug&name=$encodedName$audioFlag"
    }

    val guestShareUrl = remember(roomSlug, hostIp, audioOnly) {
        val audioFlag = if (audioOnly) "&audioOnly=1" else ""
        "https://$hostIp:${PortalCertManager.HTTPS_PORT}/video?mode=local&room=$roomSlug$audioFlag"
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
                            audioOnly -> "Local Wi-Fi HD Voice"
                            else -> "Local Wi-Fi HD Video"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1
                    )
                    Text(
                        text = "0 MB Data • Works on Chrome, Safari & Laptops",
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

            // Pure Local-First Wi-Fi P2P HD Video (zero cloud relay)

            // Ensure local HTTPS :8443 + WSS server is running before opening the WebView
            val webMgr = remember { MeshNetworkManager.webServerManager }
            val httpsScope = rememberCoroutineScope()
            val httpsReady by (webMgr?.httpsReady ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsStateWithLifecycle()
            val httpsError by (webMgr?.httpsError ?: remember { kotlinx.coroutines.flow.MutableStateFlow<String?>(null) }).collectAsStateWithLifecycle()
            val isLocalHostTarget = signalingHost == "127.0.0.1" || signalingHost == "localhost"
            LaunchedEffect(Unit) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    webMgr?.startServer(8080)
                }
            }

            // Embedded Hardware-Accelerated WebRTC Surface
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (isLocalHostTarget && !httpsReady) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (httpsError == null) {
                            CircularProgressIndicator(color = WhatsAppGreen)
                            Spacer(Modifier.height(12.dp))
                            Text("Starting secure local audio/video (:8443)…", color = Color.White, fontSize = 14.sp)
                        } else {
                            Text("Secure local call server failed to start", color = Color(0xFFEF4444), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(httpsError ?: "TLS error", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    httpsScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                        webMgr?.startServer(8080)
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Retry HTTPS :8443") }
                        }
                    }
                } else if (hasPermissions) {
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
                        "Works in Chrome, Safari & Edge over local Wi-Fi — 0 MB internet used.",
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
}
