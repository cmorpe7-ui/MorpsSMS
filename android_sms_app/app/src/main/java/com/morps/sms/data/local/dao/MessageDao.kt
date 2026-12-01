package com.morps.sms.data.local.dao

import androidx.room.*
import com.morps.sms.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

data class MessageKey(
    val sender: String,
    val timestamp: Long,
    val body: String
)

@Dao
interface MessageDao {

    // Distinct latest message per conversation thread in Inbox, with pinned chats at the top
    @Query("""
        SELECT m.* FROM messages m
        INNER JOIN (
            SELECT sender, MAX(timestamp) AS max_timestamp
            FROM messages
            WHERE isSpam = 0
            GROUP BY sender
        ) latest ON m.sender = latest.sender AND m.timestamp = latest.max_timestamp
        WHERE m.isSpam = 0
        AND m.id = (SELECT MAX(id) FROM messages WHERE isSpam = 0 AND sender = m.sender AND timestamp = latest.max_timestamp)
        ORDER BY m.isPinned DESC, m.timestamp DESC
    """)
    fun getInboxConversations(): Flow<List<MessageEntity>>

    // Distinct latest message per conversation thread in Spam
    @Query("""
        SELECT m.* FROM messages m
        INNER JOIN (
            SELECT sender, MAX(timestamp) AS max_timestamp
            FROM messages
            WHERE isSpam = 1
            GROUP BY sender
        ) latest ON m.sender = latest.sender AND m.timestamp = latest.max_timestamp
        WHERE m.isSpam = 1
        AND m.id = (SELECT MAX(id) FROM messages WHERE isSpam = 1 AND sender = m.sender AND timestamp = latest.max_timestamp)
        ORDER BY m.timestamp DESC
    """)
    fun getSpamConversations(): Flow<List<MessageEntity>>

    // Full 1-on-1 thread messages with a specific contact/number
    @Query("SELECT * FROM messages WHERE sender = :sender ORDER BY timestamp ASC")
    fun getConversationMessages(sender: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE sender = :sender ORDER BY timestamp ASC")
    suspend fun getMessagesBySender(sender: String): List<MessageEntity>

    // Unread count
    @Query("SELECT COUNT(*) FROM messages WHERE isSpam = 0 AND isRead = 0 AND isOutgoing = 0")
    fun getUnreadInboxCount(): Flow<Int>

    // Total spam count
    @Query("SELECT COUNT(DISTINCT sender) FROM messages WHERE isSpam = 1")
    fun getSpamCount(): Flow<Int>

    // Search query across any message in non-spam threads, returning each matching thread's latest message
    @Query("""
        SELECT m.* FROM messages m
        INNER JOIN (
            SELECT sender, MAX(timestamp) AS max_timestamp
            FROM messages
            WHERE isSpam = 0
            GROUP BY sender
        ) latest ON m.sender = latest.sender AND m.timestamp = latest.max_timestamp
        WHERE m.isSpam = 0
        AND m.id = (SELECT MAX(id) FROM messages WHERE isSpam = 0 AND sender = m.sender AND timestamp = latest.max_timestamp)
        AND m.sender IN (
            SELECT DISTINCT sender FROM messages
            WHERE isSpam = 0
            AND (sender LIKE '%' || :query || '%' OR senderName LIKE '%' || :query || '%' OR body LIKE '%' || :query || '%')
        )
        ORDER BY m.isPinned DESC, m.timestamp DESC
    """)
    fun searchInbox(query: String): Flow<List<MessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(messages: List<MessageEntity>)

    @Query("UPDATE messages SET isSpam = :isSpam WHERE sender = :sender")
    suspend fun updateThreadSpamStatus(sender: String, isSpam: Boolean)

    @Query("UPDATE messages SET isSpam = :isSpam WHERE sender IN (:senders)")
    suspend fun updateMultipleThreadsSpamStatus(senders: List<String>, isSpam: Boolean)

    @Query("UPDATE messages SET isPinned = :isPinned WHERE sender = :sender")
    suspend fun setThreadPinned(sender: String, isPinned: Boolean)

    @Query("UPDATE messages SET isSpam = :isSpam, spamProbability = :probability WHERE id = :id")
    suspend fun updateMessageSpamScore(id: Long, isSpam: Boolean, probability: Float)

    @Query("UPDATE messages SET isRead = :isRead WHERE id = :id")
    suspend fun updateReadStatus(id: Long, isRead: Boolean)

    @Query("UPDATE messages SET isRead = 1 WHERE sender = :sender")
    suspend fun markThreadAsRead(sender: String)

    @Query("UPDATE messages SET isRead = 1 WHERE isSpam = 0 AND isRead = 0")
    suspend fun markAllInboxAsRead()

    @Delete
    suspend fun deleteMessage(message: MessageEntity)

    @Query("DELETE FROM messages WHERE sender = :sender")
    suspend fun deleteThread(sender: String)

    @Query("DELETE FROM messages WHERE sender IN (:senders)")
    suspend fun deleteMultipleThreads(senders: List<String>)

    @Query("SELECT MAX(timestamp) FROM messages")
    suspend fun getLatestTimestamp(): Long?

    @Query("SELECT COUNT(*) FROM messages WHERE sender = :sender AND timestamp = :timestamp")
    suspend fun messageExists(sender: String, timestamp: Long): Int

    @Query("SELECT sender, timestamp, body FROM messages")
    suspend fun getAllMessageKeys(): List<MessageKey>

    @Query("SELECT sender, timestamp, body FROM messages WHERE timestamp >= :sinceTimestamp")
    suspend fun getMessageKeysSince(sinceTimestamp: Long): List<MessageKey>

    @Query("SELECT * FROM messages WHERE isStarred = 1 ORDER BY timestamp DESC")
    fun getStarredMessages(): Flow<List<MessageEntity>>

    @Query("UPDATE messages SET isStarred = :isStarred WHERE id = :id")
    suspend fun updateStarredStatus(id: Long, isStarred: Boolean)

    @Query("SELECT * FROM messages ORDER BY timestamp ASC")
    suspend fun getAllMessagesList(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE isSpam = 0 ORDER BY timestamp DESC")
    suspend fun getNonSpamMessagesList(): List<MessageEntity>
}
