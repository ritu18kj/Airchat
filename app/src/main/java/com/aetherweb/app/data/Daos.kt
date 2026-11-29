package com.aetherweb.app.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    fun getAllMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE deliveryStatus != 'DELIVERED' AND isFromMe = 1 ORDER BY timestamp ASC")
    suspend fun getPendingOutboxMessages(): List<ChatMessageEntity>

    @Query("UPDATE chat_messages SET deliveryStatus = :status, outboxPayloadJson = NULL WHERE messageUuid = :messageUuid")
    suspend fun markDeliveryStatusByUuid(messageUuid: String, status: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAllMessages()

    @Query("SELECT * FROM known_peers ORDER BY lastSeen DESC")
    suspend fun getAllKnownPeers(): List<KnownPeerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertKnownPeer(peer: KnownPeerEntity)

    @Query("DELETE FROM known_peers")
    suspend fun deleteAllKnownPeers()
}

@Dao
interface CallLogDao {
    @Query("SELECT * FROM call_logs ORDER BY timestamp DESC")
    fun getAllCallLogs(): Flow<List<CallLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCallLog(callLog: CallLogEntity): Long

    @Query("DELETE FROM call_logs")
    suspend fun deleteAllCallLogs()
}
