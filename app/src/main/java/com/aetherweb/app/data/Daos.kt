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

@Dao
interface DtnBundleDao {
    @Query("SELECT * FROM dtn_bundles WHERE status = 'PENDING' AND expiresAtMs > :nowMs ORDER BY priority ASC, createdAtMs ASC LIMIT :limit")
    fun observePendingBundles(nowMs: Long = System.currentTimeMillis(), limit: Int = 100): Flow<List<DtnBundleEntity>>

    @Query("SELECT * FROM dtn_bundles WHERE status = 'PENDING' AND expiresAtMs > :nowMs ORDER BY priority ASC, createdAtMs ASC LIMIT :limit")
    suspend fun getPendingBundles(nowMs: Long = System.currentTimeMillis(), limit: Int = 200): List<DtnBundleEntity>

    @Query("SELECT bundleId FROM dtn_bundles WHERE status = 'PENDING' AND expiresAtMs > :nowMs")
    suspend fun getAllPendingIds(nowMs: Long = System.currentTimeMillis()): List<Long>

    @Query("SELECT COUNT(*) FROM dtn_bundles WHERE status = 'PENDING' AND expiresAtMs > :nowMs")
    fun observePendingCount(nowMs: Long = System.currentTimeMillis()): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(bundle: DtnBundleEntity): Long

    @Query("UPDATE dtn_bundles SET status = :status WHERE bundleId = :bundleId")
    suspend fun updateStatus(bundleId: Long, status: String)

    @Query("UPDATE dtn_bundles SET retryCount = retryCount + 1 WHERE bundleId = :bundleId")
    suspend fun incrementRetry(bundleId: Long)

    @Query("DELETE FROM dtn_bundles WHERE expiresAtMs <= :nowMs OR status = 'DELIVERED'")
    suspend fun pruneExpiredOrDelivered(nowMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM dtn_bundles")
    suspend fun clearAll()
}
