package com.aetherweb.app.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.aetherweb.app.ChatMessage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// WhatsApp Palette Constants
val WhatsAppGreen = Color(0xFF25D366)
val WhatsAppTealDark = Color(0xFF075E54)
val WhatsAppOutgoingDark = Color(0xFF005D4B) // WhatsApp dark mode outgoing bubble
val WhatsAppIncomingDark = Color(0xFF1F2C34) // WhatsApp dark mode incoming bubble
val WhatsAppSystemBubble = Color(0xFF182229)
val WhatsAppSubtleText = Color(0xFF8696A0)
val WhatsAppCheckmarkBlue = Color(0xFF53BDEB)
val WhatsAppChatBackgroundDark = Color(0xFF0B141B) // Authentic WhatsApp dark wallpaper background

val SenderPalette = listOf(
    Color(0xFF25D366), // WhatsApp Green
    Color(0xFF53BDEB), // WhatsApp Cyan
    Color(0xFFE542A3), // Pink
    Color(0xFFFF9800), // Orange
    Color(0xFF9C27B0), // Purple
    Color(0xFF00BCD4), // Teal
    Color(0xFFFF5252)  // Coral
)

@Composable
fun WhatsAppDatePill(
    text: String = "Today",
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = WhatsAppSystemBubble.copy(alpha = 0.95f),
            shape = RoundedCornerShape(8.dp),
            shadowElevation = 1.dp
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = WhatsAppSubtleText,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatBubble(
    message: ChatMessage,
    onUserClick: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onSaveFile: ((String) -> Unit)? = null,
    onSaveImage: ((String) -> Unit)? = null,
    isMentioned: Boolean = false,
    isPinned: Boolean = false,
    onPinMessage: (() -> Unit)? = null,
    knownUserIds: Map<String, String> = emptyMap(),
    isFirstInThread: Boolean = true,
    isLastInThread: Boolean = true,
    onLaunchTool: ((toolId: String, title: String, code: String, lang: String) -> Unit)? = null
) {
    val isSystem = message.senderName == "System" || message.senderId == "System"
    val isFromMe = message.isFromMe

    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val formattedTime = remember(message.timestamp) {
        if (message.timestamp > 0) timeFormat.format(Date(message.timestamp)) else ""
    }

    if (isSystem) {
        // WhatsApp System Pill
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = WhatsAppSystemBubble.copy(alpha = 0.95f),
                shape = RoundedCornerShape(8.dp),
                shadowElevation = 1.dp
            ) {
                Text(
                    text = message.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = WhatsAppSubtleText,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }
        return
    }

    // WhatsApp Message Bubble
    val align = if (isFromMe) Alignment.End else Alignment.Start
    val isEmergency = message.isEmergency || message.message.startsWith("🚨 [SOS") || message.message.startsWith("[SOS EMERGENCY")
    val bubbleColor = when {
        isEmergency -> Color(0xFF5A1A1A) // High-priority SOS red tint
        isMentioned -> Color(0xFF3B3B18)
        isFromMe -> WhatsAppOutgoingDark
        else -> WhatsAppIncomingDark
    }

    // Authentic WhatsApp threaded asymmetric corner radius
    // When grouped in a thread:
    // For Outgoing: topEnd is sharp (2.dp) only on first message; bottomEnd is sharp (2.dp) on middle messages
    // For Incoming: topStart is sharp (2.dp) only on first message; bottomStart is sharp (2.dp) on middle messages
    val bubbleShape = if (isFromMe) {
        RoundedCornerShape(
            topStart = 14.dp,
            topEnd = if (isFirstInThread) 2.dp else 12.dp,
            bottomStart = 14.dp,
            bottomEnd = if (isLastInThread) 14.dp else 4.dp
        )
    } else {
        RoundedCornerShape(
            topStart = if (isFirstInThread) 2.dp else 12.dp,
            topEnd = 14.dp,
            bottomStart = if (isLastInThread) 14.dp else 4.dp,
            bottomEnd = 14.dp
        )
    }

    val senderColor = remember(message.senderId) {
        SenderPalette[kotlin.math.abs(message.senderId.hashCode()) % SenderPalette.size]
    }

    val senderHandle = remember(message.senderHandle, message.senderId, knownUserIds) {
        if (message.senderHandle.isNotBlank()) message.senderHandle
        else knownUserIds[message.senderId] ?: "@${message.senderName.lowercase().replace("[^a-z0-9_]".toRegex(), "")}"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (isFromMe) 52.dp else 4.dp,
                end = if (isFromMe) 4.dp else 52.dp,
                top = if (isFirstInThread) 4.dp else 1.dp,
                bottom = if (isLastInThread) 4.dp else 1.dp
            ),
        horizontalAlignment = align
    ) {
        var showDropdownMenu by remember { mutableStateOf(false) }

        val bubbleBorderColor = when {
            isEmergency -> Color(0xFFFF5252).copy(alpha = 0.7f)
            isMentioned -> Color(0xFFFFB74D).copy(alpha = 0.6f)
            isFromMe -> Color(0xFF1F7A63)
            else -> Color(0xFF2B3B45)
        }

        Box {
            Surface(
                color = bubbleColor,
                shape = bubbleShape,
                border = androidx.compose.foundation.BorderStroke(1.dp, bubbleBorderColor),
                shadowElevation = 1.dp,
                modifier = Modifier
                    .widthIn(min = 72.dp, max = 340.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { showDropdownMenu = true }
                    )
            ) {
                Column(
                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 4.dp)
                ) {
                    if (isPinned) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(bottom = 2.dp)
                        ) {
                            Icon(
                                Icons.Default.PushPin,
                                contentDescription = "Pinned",
                                tint = WhatsAppGreen,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Pinned Message",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = WhatsAppGreen
                            )
                        }
                    }
                // Sender Header for Incoming group chats: only shown on first message in sender thread
                if (!isFromMe && isFirstInThread) {
                    val isAiAssistant = message.senderName.contains("Mesh Internet Gateway") ||
                        message.senderName.contains("AirChat AI") ||
                        message.senderId == "system_gateway"
                    val displaySenderName = if (isAiAssistant) "✨ AirChat AI" else message.senderName
                    val displaySenderHandle = if (isAiAssistant) "@ai" else senderHandle
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clickable { onUserClick() }
                            .padding(bottom = 2.dp)
                    ) {
                        Text(
                            text = displaySenderName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = senderColor
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = displaySenderHandle,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF8696A0),
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            Icons.Default.VerifiedUser,
                            contentDescription = "Mesh Verified",
                            modifier = Modifier.size(11.dp),
                            tint = senderColor.copy(alpha = 0.7f)
                        )
                        if (message.recipientId != null) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = Color(0xFF203540)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Lock, contentDescription = null, tint = WhatsAppCheckmarkBlue, modifier = Modifier.size(9.dp))
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("Direct", fontSize = 9.sp, color = WhatsAppCheckmarkBlue, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else if (isFromMe && message.recipientId != null && isFirstInThread) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 2.dp)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF8696A0), modifier = Modifier.size(10.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("Direct 1-1 Message", fontSize = 10.sp, color = Color(0xFF8696A0), fontWeight = FontWeight.SemiBold)
                    }
                }

                val isInteractiveTool = message.message.startsWith("{\"type\":\"interactive_tool\"")
                val urlRegex = "(http|https)://[^\\s]+".toRegex()
                val match = if (!isInteractiveTool) urlRegex.find(message.message) else null
                val textWithoutUrl = if (match != null && message.message.startsWith("Shared a file: ")) {
                    ""
                } else {
                    message.message
                }

                if (isInteractiveTool) {
                    val toolObj = remember(message.message) {
                        try { org.json.JSONObject(message.message) } catch (e: Exception) { null }
                    }
                    if (toolObj != null) {
                        val toolId = toolObj.optString("toolId", "")
                        val toolTitle = toolObj.optString("title", "Interactive Web Tool")
                        val toolAuthor = toolObj.optString("author", "Peer")
                        val toolLang = toolObj.optString("language", "HTML")
                        val toolCode = toolObj.optString("code", "")

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF334155))
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color(0xFF38BDF8).copy(alpha = 0.2f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("⚡", fontSize = 20.sp)
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            toolTitle,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF38BDF8),
                                            fontSize = 14.sp
                                        )
                                        Text(
                                            "Interactive $toolLang Tool by $toolAuthor",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Button(
                                    onClick = { onLaunchTool?.invoke(toolId, toolTitle, toolCode, toolLang) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Launch Live Tool", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                } else {
                    // Strip any legacy developer telemetry lines so users only see clean message content
                    val cleanDisplayText = remember(textWithoutUrl) {
                        textWithoutUrl.lines()
                            .filterNot { line ->
                                val t = line.trim()
                                (t.startsWith("_(⚡") && t.endsWith(")_")) ||
                                    t.startsWith("🧠 *Micro-Packet") ||
                                    t.startsWith("🧠 *Offline ") ||
                                    t.startsWith("*Q:*")
                            }
                            .joinToString("\n")
                            .trim()
                    }

                    if (cleanDisplayText.isNotEmpty()) {
                        SelectionContainer {
                            Text(
                                text = cleanDisplayText,
                                color = Color(0xFFE9EDEF),
                                fontSize = 15.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }

                // Embedded Media / Voice Note / File Handling
                if (match != null) {
                    val url = match.value
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val localFile = remember(url) { com.aetherweb.app.MeshStorageManager.findLocalFile(context, url) }
                    
                    val isImage = remember(url) { com.aetherweb.app.MeshStorageManager.isImageFile(url) }
                    val isAudio = remember(url) { com.aetherweb.app.MeshStorageManager.isAudioFile(url) }

                    Spacer(modifier = Modifier.height(6.dp))
                    if (isImage) {
                        // Direct local file resolution: prioritize local disk file to eliminate blank boxes
                        val imageModel: Any = localFile ?: url
                        val imageRequest = remember(imageModel, context) {
                            coil.request.ImageRequest.Builder(context)
                                .data(imageModel)
                                .crossfade(true)
                                .build()
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF101920))
                        ) {
                            AsyncImage(
                                model = imageRequest,
                                contentDescription = "Shared Image",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 260.dp)
                                    .clickable { onOpenUrl(url) },
                                contentScale = ContentScale.Crop
                            )
                            
                            // Top-right download/save to gallery action button
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .clickable {
                                        onSaveImage?.invoke(url) ?: onOpenUrl(url)
                                    }
                            ) {
                                Icon(
                                    Icons.Default.ArrowDownward,
                                    contentDescription = "Save to Gallery",
                                    tint = Color.White,
                                    modifier = Modifier
                                        .padding(6.dp)
                                        .size(16.dp)
                                )
                            }
                        }
                    } else if (isAudio) {
                        InteractiveVoiceNoteBubble(
                            audioUrl = url,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    } else {
                        // Rich WhatsApp-style File / Document card
                        val fileName = remember(url) { com.aetherweb.app.MeshStorageManager.sanitizeFileName(url) }
                        val ext = remember(fileName) { com.aetherweb.app.MeshStorageManager.getFileExtension(fileName).uppercase() }
                        val mimeType = remember(fileName) { com.aetherweb.app.MeshStorageManager.getMimeType(fileName) }

                        val isPdf = ext == "PDF" || mimeType.contains("pdf")
                        val isApk = ext == "APK" || mimeType.contains("package-archive")
                        val isZip = ext in listOf("ZIP", "RAR", "7Z", "TAR", "GZ")

                        val fileTypeColor = when {
                            isPdf -> Color(0xFFEF5350) // Red
                            isApk -> Color(0xFF26A69A) // Teal
                            isZip -> Color(0xFF42A5F5) // Blue
                            else -> WhatsAppGreen
                        }

                        val fileSizeDisplay = remember(localFile, message.message) {
                            if (localFile != null && localFile.length() > 0) {
                                com.aetherweb.app.MeshStorageManager.formatFileSize(localFile.length())
                            } else {
                                val sizeRegex = "\\(([0-9.]+\\s*(?:MB|KB|GB|B))\\)".toRegex(RegexOption.IGNORE_CASE)
                                sizeRegex.find(message.message)?.groupValues?.get(1) ?: (if (ext.isNotEmpty()) ext else "FILE")
                            }
                        }

                        Surface(
                            color = Color(0xFF141E24),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenUrl(url) }
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = fileTypeColor.copy(alpha = 0.2f),
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.InsertDriveFile,
                                            contentDescription = ext,
                                            tint = fileTypeColor,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = fileName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color(0xFFE9EDEF),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        fontSize = 13.sp
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (ext.isNotEmpty()) {
                                            Surface(
                                                shape = RoundedCornerShape(3.dp),
                                                color = fileTypeColor.copy(alpha = 0.25f)
                                            ) {
                                                Text(
                                                    text = ext,
                                                    color = fileTypeColor,
                                                    fontSize = 8.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(4.dp))
                                        }
                                        Text(
                                            text = fileSizeDisplay,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = WhatsAppSubtleText,
                                            fontSize = 10.sp
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(4.dp))

                                IconButton(
                                    onClick = {
                                        onSaveFile?.invoke(url) ?: onOpenUrl(url)
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.ArrowDownward,
                                        contentDescription = "Save to Downloads",
                                        tint = WhatsAppGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // WhatsApp-style timestamp and delivery ticks at bottom-right
                Row(
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (message.isBurner) {
                        Text("🔥 ", fontSize = 10.sp)
                    }
                    Text(
                        text = formattedTime,
                        fontSize = 11.sp,
                        color = WhatsAppSubtleText
                    )
                    // Bitchat rule: Delivery receipts shown on 1:1 private messages only; public chat stays receipt-free
                    if (isFromMe && message.recipientId != null) {
                        Spacer(modifier = Modifier.width(4.dp))
                        when (message.deliveryStatus) {
                            com.aetherweb.app.DeliveryStatus.PENDING -> {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = "Sending...",
                                    modifier = Modifier.size(13.dp),
                                    tint = WhatsAppSubtleText
                                )
                            }
                            com.aetherweb.app.DeliveryStatus.SENT -> {
                                Icon(
                                    Icons.Default.Done,
                                    contentDescription = "Sent",
                                    modifier = Modifier.size(14.dp),
                                    tint = WhatsAppSubtleText
                                )
                            }
                            com.aetherweb.app.DeliveryStatus.DELIVERED -> {
                                Icon(
                                    Icons.Default.DoneAll,
                                    contentDescription = "Delivered",
                                    modifier = Modifier.size(15.dp),
                                    tint = WhatsAppCheckmarkBlue
                                )
                            }
                        }
                    }
                }
            }

            DropdownMenu(
                expanded = showDropdownMenu,
                onDismissRequest = { showDropdownMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text(if (isPinned) "Unpin Message" else "📌 Pin Message") },
                    onClick = {
                        showDropdownMenu = false
                        onPinMessage?.invoke()
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = "Pin",
                            tint = WhatsAppGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                val context = androidx.compose.ui.platform.LocalContext.current
                DropdownMenuItem(
                    text = { Text("Copy Text") },
                    onClick = {
                        showDropdownMenu = false
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        val clip = android.content.ClipData.newPlainText("chat_msg", message.message)
                        clipboard?.setPrimaryClip(clip)
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = "Copy",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }
        }
    }
}
}

@Composable
fun ChatInput(
    text: String,
    onTextChange: (String) -> Unit,
    onSendMessage: (String) -> Unit,
    onFilePick: () -> Unit,
    onCameraClick: () -> Unit = {},
    onQrShareClick: (() -> Unit)? = null,
    onClipboardPushClick: (() -> Unit)? = null,
    selectedSendMode: com.aetherweb.app.hybrid.SendMode = com.aetherweb.app.hybrid.SendMode.AUTO,
    onSelectSendMode: (com.aetherweb.app.hybrid.SendMode) -> Unit = {},
    onMicClick: () -> Unit,
    onCancelRecording: () -> Unit = onMicClick,
    isRecording: Boolean = false,
    modifier: Modifier = Modifier
) {
    var recordTimerSeconds by remember { mutableIntStateOf(0) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var showModeMenu by remember { mutableStateOf(false) }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            recordTimerSeconds = 0
            while (isRecording) {
                kotlinx.coroutines.delay(1000)
                recordTimerSeconds++
            }
        } else {
            recordTimerSeconds = 0
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            color = Color(0xFF1E293B),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF334155)),
            shadowElevation = 2.dp
        ) {
            if (isRecording) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val infiniteTransition = rememberInfiniteTransition(label = "RecBlink")
                    val alpha by infiniteTransition.animateFloat(
                        initialValue = 1f,
                        targetValue = 0.2f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(600, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "RecDot"
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEF4444).copy(alpha = alpha))
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = String.format("%02d:%02d", recordTimerSeconds / 60, recordTimerSeconds % 60),
                        color = Color(0xFFF8FAFC),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = onCancelRecording,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Cancel", color = Color(0xFFEF4444), fontSize = 13.5.sp)
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF10B981))
                            .clickable(onClick = onMicClick)
                            .testTag("send_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.ArrowUpward,
                            contentDescription = "Send Voice Note",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 8.dp)
                ) {
                    // Upper tier: clean multi-line message input (AI Studio / WhatsApp unified style)
                    TextField(
                        value = text,
                        onValueChange = onTextChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("message_input"),
                        placeholder = {
                            Text(
                                text = "Message, drop file, or tap mic…",
                                color = Color(0xFF94A3B8),
                                fontSize = 15.sp,
                                maxLines = 1
                            )
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedTextColor = Color(0xFFF8FAFC),
                            unfocusedTextColor = Color(0xFFF8FAFC),
                            cursorColor = Color(0xFF10B981)
                        ),
                        maxLines = 5
                    )

                    // Lower tier inside the exact same card: [+]  ...  [Auto ▾]  [Mic]  [↑]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Left: Unified [+] attach circle
                        Box {
                            Surface(
                                onClick = { showAttachMenu = true },
                                shape = CircleShape,
                                color = Color(0xFF0F172A),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF334155)),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(40.dp)
                                    .testTag("composer_plus_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = "Attach photo, file, or share link",
                                        tint = Color(0xFFF8FAFC),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showAttachMenu,
                                onDismissRequest = { showAttachMenu = false }
                            ) {
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(19.dp)) },
                                    text = { Text("Photo / Video") },
                                    onClick = { showAttachMenu = false; onCameraClick() }
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.AttachFile, contentDescription = null, tint = Color(0xFF3B82F6), modifier = Modifier.size(19.dp)) },
                                    text = { Text("Any File (Full Quality)") },
                                    onClick = { showAttachMenu = false; onFilePick() }
                                )
                                if (onQrShareClick != null) {
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.QrCode2, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(19.dp)) },
                                        text = { Text("Share My QR / Link") },
                                        onClick = { showAttachMenu = false; onQrShareClick() }
                                    )
                                }
                                if (onClipboardPushClick != null) {
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.ContentPaste, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(19.dp)) },
                                        text = { Text("Paste Clipboard to Chat") },
                                        onClick = { showAttachMenu = false; onClipboardPushClick() }
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        // Subtle Auto ▾ chip (matches AI Studio's "Default ▾" pill)
                        Box {
                            Surface(
                                onClick = { showModeMenu = true },
                                shape = RoundedCornerShape(16.dp),
                                color = Color.Transparent,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("composer_mode_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = selectedSendMode.label,
                                        color = if (selectedSendMode == com.aetherweb.app.hybrid.SendMode.LONG_RANGE) Color(0xFF10B981) else Color(0xFFCBD5E1),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = "Delivery mode",
                                        tint = Color(0xFF94A3B8),
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showModeMenu,
                                onDismissRequest = { showModeMenu = false }
                            ) {
                                com.aetherweb.app.hybrid.SendMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = when (mode) {
                                                    com.aetherweb.app.hybrid.SendMode.AUTO -> Icons.Default.AutoAwesome
                                                    com.aetherweb.app.hybrid.SendMode.LONG_RANGE -> Icons.Default.CellTower
                                                    com.aetherweb.app.hybrid.SendMode.NEARBY_ONLY -> Icons.Default.WifiTethering
                                                },
                                                contentDescription = null,
                                                tint = if (mode == selectedSendMode) Color(0xFF10B981) else Color(0xFF94A3B8),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        text = {
                                            Column {
                                                Text(mode.label, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                                Text(mode.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                            }
                                        },
                                        onClick = {
                                            showModeMenu = false
                                            onSelectSendMode(mode)
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.width(4.dp))

                        // Mic circle button
                        Surface(
                            onClick = onMicClick,
                            shape = CircleShape,
                            color = Color(0xFF0F172A),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF334155)),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(40.dp)
                                .testTag("composer_mic_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Mic,
                                    contentDescription = "Record Voice Note",
                                    tint = Color(0xFFF8FAFC),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        Spacer(Modifier.width(6.dp))

                        // Bright crisp Send [↑] circle button
                        val isTyping = text.isNotBlank()
                        Surface(
                            onClick = {
                                if (isTyping) onSendMessage(text)
                            },
                            enabled = isTyping,
                            shape = CircleShape,
                            color = if (isTyping) Color(0xFFF8FAFC) else Color(0xFF334155),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(40.dp)
                                .testTag("send_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.ArrowUpward,
                                    contentDescription = "Send Message",
                                    tint = if (isTyping) Color(0xFF0F172A) else Color(0xFF64748B),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
