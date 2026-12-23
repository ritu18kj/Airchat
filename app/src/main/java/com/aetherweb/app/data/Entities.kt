package com.aetherweb.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageUuid: String = "",
    val senderId: String,
    val senderName: String,
    val recipientId: String? = null,
    val message: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isFromMe: Boolean,
    val messageType: String = "text",
    val fileUrl: String? = null,
    val isEncrypted: Boolean = false,
    val deliveryStatus: String = "DELIVERED",
    val outboxPayloadJson: String? = null
)

@Entity(tableName = "call_logs")
data class CallLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val peerId: String,
    val peerName: String,
    val callType: String, // "INCOMING", "OUTGOING", "MISSED"
    val timestamp: Long = System.currentTimeMillis(),
    val durationSeconds: Int = 0,
    val isVideo: Boolean = false
)

@Entity(tableName = "known_peers")
data class KnownPeerEntity(
    @PrimaryKey val peerId: String,
    val displayName: String,
    val handle: String = "",
    val lastSeen: Long = System.currentTimeMillis()
)

@Entity(tableName = "dtn_bundles")
data class DtnBundleEntity(
    @PrimaryKey val bundleId: Long,
    val originalMessageUuid: String,
    val senderId: String,
    val senderName: String,
    val priority: Int,             // 0=P0_SOS .. 4=P4_BULK
    val ttlRemaining: Int,
    val hopCount: Int,
    val wireBytes: ByteArray,
    val rawPayloadJson: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = System.currentTimeMillis() + 24 * 60 * 60 * 1000L,
    val retryCount: Int = 0,
    val status: String = "PENDING" // PENDING, FORWARDED, DELIVERED, EXPIRED
)

