package com.morps.sms.data.repository

import android.content.Context
import android.provider.Telephony
import com.morps.sms.data.importer.SmsSyncManager
import com.morps.sms.data.local.AppDatabase
import com.morps.sms.data.local.entity.BlockedNumberEntity
import com.morps.sms.data.local.entity.MessageEntity
import com.morps.sms.data.local.entity.WordStatEntity
import com.morps.sms.data.local.prefs.AppSettingsManager
import com.morps.sms.ml.BayesClassifier
import com.morps.sms.util.SmartMessageAnalyzer
import com.morps.sms.util.SmsSender
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

class SmsRepository(
    private val database: AppDatabase,
    private val context: Context? = null
) {

    private val messageDao = database.messageDao()
    private val wordStatDao = database.wordStatDao()
    private val blockedNumberDao = database.blockedNumberDao()

    val inboxMessages: Flow<List<MessageEntity>> = messageDao.getInboxConversations()
    val spamMessages: Flow<List<MessageEntity>> = messageDao.getSpamConversations()
    val starredMessages: Flow<List<MessageEntity>> = messageDao.getStarredMessages()
    val unreadCount: Flow<Int> = messageDao.getUnreadInboxCount()
    val spamCount: Flow<Int> = messageDao.getSpamCount()

    fun searchInbox(query: String): Flow<List<MessageEntity>> = messageDao.searchInbox(query)

    fun getConversationMessages(sender: String): Flow<List<MessageEntity>> =
        messageDao.getConversationMessages(SmartMessageAnalyzer.normalizeAddress(sender))

    fun getBlockedNumbers(): Flow<List<BlockedNumberEntity>> = blockedNumberDao.getAllBlockedNumbers()

    suspend fun saveIncomingMessage(
        sender: String,
        senderName: String?,
        body: String,
        isContact: Boolean,
        contactPhotoUri: String? = null,
        timestamp: Long = System.currentTimeMillis(),
        subId: Int = -1
    ): MessageEntity {
        val normalizedSender = SmartMessageAnalyzer.normalizeAddress(sender).ifBlank { "Unknown" }

        // 1. Manual Blacklist check: If explicitly blocked, mark as spam immediately
        val isExplicitlyBlocked = blockedNumberDao.isBlocked(normalizedSender)

        // Read user-customized AI thresholds and whitelist preferences
        val settings = context?.let { AppSettingsManager.getInstance(it) }
        val threshold = settings?.spamThreshold?.value ?: 0.70f
        val whitelistContacts = settings?.whitelistContacts?.value ?: true
        val phShield = settings?.philippineShield?.value ?: true

        // 2. Evaluate active threat reason
        val threatReason = if (phShield) BayesClassifier.getThreatReason(body, normalizedSender) else null

        // 3. Only treat as authentic OTP if there are NO URLs and NO scam/threat signals
        val isAuthenticOtp = threatReason == null && SmartMessageAnalyzer.isSafeOtp(normalizedSender, body)

        val (spamProbability, isSpam) = when {
            isExplicitlyBlocked -> Pair(1.0f, true)
            isContact && whitelistContacts -> Pair(0.0f, false)
            threatReason != null -> Pair(0.95f, true)
            isAuthenticOtp -> Pair(0.0f, false)
            else -> {
                val score = BayesClassifier.predict(wordStatDao, body, phShield, normalizedSender)
                Pair(score, score >= threshold)
            }
        }

        val normalizedTimestamp = if (timestamp in 1L..99999999999L) timestamp * 1000L else if (timestamp > 0) timestamp else System.currentTimeMillis()

        val entity = MessageEntity(
            sender = normalizedSender,
            senderName = senderName,
            body = body,
            timestamp = normalizedTimestamp,
            isSpam = isSpam,
            spamProbability = spamProbability,
            isRead = false,
            isOutgoing = false,
            subId = subId,
            contactPhotoUri = contactPhotoUri
        )

        val id = messageDao.insertMessage(entity)
        return entity.copy(id = id)
    }

    suspend fun sendOutgoingSms(
        context: Context,
        recipient: String,
        body: String,
        subId: Int
    ): Result<MessageEntity> {
        return SmsSender.sendAndSaveSms(context, database, recipient, body, subId)
    }

    suspend fun markAsSpam(message: MessageEntity) {
        val normalizedSender = SmartMessageAnalyzer.normalizeAddress(message.sender)
        messageDao.updateThreadSpamStatus(normalizedSender, isSpam = true)
        blockedNumberDao.blockNumber(
            BlockedNumberEntity(
                phoneNumber = normalizedSender,
                reason = "Reported Spam"
            )
        )
        val threadMessages = messageDao.getMessagesBySender(normalizedSender)
        if (threadMessages.isNotEmpty()) {
            for (msg in threadMessages) {
                BayesClassifier.train(wordStatDao, msg.body, isSpam = true)
            }
        } else {
            BayesClassifier.train(wordStatDao, message.body, isSpam = true)
        }
    }

    suspend fun markAsNotSpam(message: MessageEntity) {
        val normalizedSender = SmartMessageAnalyzer.normalizeAddress(message.sender)
        messageDao.updateThreadSpamStatus(normalizedSender, isSpam = false)
        blockedNumberDao.unblockByNumber(normalizedSender)
        val threadMessages = messageDao.getMessagesBySender(normalizedSender)
        if (threadMessages.isNotEmpty()) {
            for (msg in threadMessages) {
                BayesClassifier.untrainSpamAndLearnHam(wordStatDao, msg.body)
            }
        } else {
            BayesClassifier.untrainSpamAndLearnHam(wordStatDao, message.body)
        }
    }

    suspend fun markMultipleAsSpam(senders: List<String>) {
        val normalizedSenders = senders.map { SmartMessageAnalyzer.normalizeAddress(it) }.distinct()
        if (normalizedSenders.isEmpty()) return
        messageDao.updateMultipleThreadsSpamStatus(normalizedSenders, isSpam = true)
        for (sender in normalizedSenders) {
            blockedNumberDao.blockNumber(
                BlockedNumberEntity(
                    phoneNumber = sender,
                    reason = "Reported Spam"
                )
            )
            val threadMessages = messageDao.getMessagesBySender(sender)
            for (msg in threadMessages) {
                BayesClassifier.train(wordStatDao, msg.body, isSpam = true)
            }
        }
    }

    suspend fun togglePin(sender: String, isPinned: Boolean) {
        messageDao.setThreadPinned(SmartMessageAnalyzer.normalizeAddress(sender), isPinned)
    }

    suspend fun toggleStar(id: Long, isStarred: Boolean) {
        messageDao.updateStarredStatus(id, isStarred)
    }

    suspend fun toggleReadStatus(id: Long, isRead: Boolean) {
        messageDao.updateReadStatus(id, isRead)
    }

    suspend fun markAsUnread(id: Long) {
        messageDao.updateReadStatus(id, false)
    }

    suspend fun markThreadAsRead(sender: String) {
        messageDao.markThreadAsRead(SmartMessageAnalyzer.normalizeAddress(sender))
    }

    suspend fun markAllInboxAsRead() {
        messageDao.markAllInboxAsRead()
    }

    suspend fun deleteMessage(message: MessageEntity) {
        messageDao.deleteMessage(message)
        context?.let { ctx ->
            try {
                ctx.contentResolver.delete(
                    Telephony.Sms.CONTENT_URI,
                    "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.DATE} = ?",
                    arrayOf(message.sender, message.timestamp.toString())
                )
            } catch (_: Exception) {}
        }
    }

    suspend fun deleteThread(sender: String) {
        val normalizedSender = SmartMessageAnalyzer.normalizeAddress(sender)
        messageDao.deleteThread(normalizedSender)
        context?.let { ctx ->
            try {
                ctx.contentResolver.delete(
                    Telephony.Sms.CONTENT_URI,
                    "${Telephony.Sms.ADDRESS} = ?",
                    arrayOf(normalizedSender)
                )
            } catch (_: Exception) {}
        }
    }

    suspend fun deleteMultipleThreads(senders: List<String>) {
        val normalizedSenders = senders.map { SmartMessageAnalyzer.normalizeAddress(it) }.distinct()
        if (normalizedSenders.isEmpty()) return
        messageDao.deleteMultipleThreads(normalizedSenders)
        context?.let { ctx ->
            for (sender in normalizedSenders) {
                try {
                    ctx.contentResolver.delete(
                        Telephony.Sms.CONTENT_URI,
                        "${Telephony.Sms.ADDRESS} = ?",
                        arrayOf(sender)
                    )
                } catch (_: Exception) {}
            }
        }
    }

    suspend fun deleteAndMarkSpam(message: MessageEntity) {
        markAsSpam(message)
        messageDao.deleteThread(SmartMessageAnalyzer.normalizeAddress(message.sender))
    }

    suspend fun blockNumber(phoneNumber: String, reason: String = "Manual Block") {
        val normalized = SmartMessageAnalyzer.normalizeAddress(phoneNumber)
        if (normalized.isBlank()) return
        blockedNumberDao.blockNumber(BlockedNumberEntity(normalized, reason))
        messageDao.updateThreadSpamStatus(normalized, true)
    }

    suspend fun unblockNumber(phoneNumber: String) {
        val normalized = SmartMessageAnalyzer.normalizeAddress(phoneNumber)
        blockedNumberDao.unblockByNumber(normalized)
        messageDao.updateThreadSpamStatus(normalized, false)
    }

    suspend fun syncExistingSms(context: Context, forceFullSync: Boolean = false) {
        SmsSyncManager.syncExistingSmsIfNeeded(context, database, forceFullSync)
    }

    suspend fun getNonSpamMessages(): List<MessageEntity> {
        return messageDao.getNonSpamMessagesList()
    }

    suspend fun exportBackupJson(): String {
        val root = JSONObject()
        val allMsgs = messageDao.getAllMessagesList()
        val msgsArray = JSONArray()
        for (m in allMsgs) {
            val obj = JSONObject().apply {
                put("sender", m.sender)
                put("senderName", m.senderName ?: "")
                put("body", m.body)
                put("timestamp", m.timestamp)
                put("isSpam", m.isSpam)
                put("isRead", m.isRead)
                put("isOutgoing", m.isOutgoing)
                put("isPinned", m.isPinned)
                put("isStarred", m.isStarred)
                put("subId", m.subId)
            }
            msgsArray.put(obj)
        }
        root.put("messages", msgsArray)

        val blockedArray = JSONArray()
        for (b in blockedNumberDao.getAllBlockedNumbersList()) {
            blockedArray.put(
                JSONObject().apply {
                    put("phoneNumber", b.phoneNumber)
                    put("reason", b.reason)
                    put("timestamp", b.timestamp)
                }
            )
        }
        root.put("blockedNumbers", blockedArray)

        val wordStatsArray = JSONArray()
        for (w in wordStatDao.getAllStats()) {
            wordStatsArray.put(
                JSONObject().apply {
                    put("word", w.word)
                    put("hamCount", w.hamCount)
                    put("spamCount", w.spamCount)
                }
            )
        }
        root.put("wordStats", wordStatsArray)

        root.put("version", 2)
        root.put("exportedAt", System.currentTimeMillis())
        return root.toString(2)
    }

    suspend fun importBackupJson(jsonString: String): Boolean {
        return try {
            val root = JSONObject(jsonString)
            val msgsArray = root.getJSONArray("messages")
            val toInsert = mutableListOf<MessageEntity>()
            for (i in 0 until msgsArray.length()) {
                val obj = msgsArray.getJSONObject(i)
                val sender = SmartMessageAnalyzer.normalizeAddress(obj.getString("sender"))
                val timestamp = obj.getLong("timestamp")
                if (sender.isNotBlank() && messageDao.messageExists(sender, timestamp) == 0) {
                    toInsert.add(
                        MessageEntity(
                            sender = sender,
                            senderName = obj.optString("senderName").takeIf { it.isNotBlank() },
                            body = obj.getString("body"),
                            timestamp = timestamp,
                            isSpam = obj.optBoolean("isSpam", false),
                            isRead = obj.optBoolean("isRead", true),
                            isOutgoing = obj.optBoolean("isOutgoing", false),
                            isPinned = obj.optBoolean("isPinned", false),
                            isStarred = obj.optBoolean("isStarred", false),
                            subId = obj.optInt("subId", -1)
                        )
                    )
                }
            }
            if (toInsert.isNotEmpty()) {
                messageDao.insertAll(toInsert)
            }

            val blockedArray = root.optJSONArray("blockedNumbers")
            if (blockedArray != null) {
                for (i in 0 until blockedArray.length()) {
                    val obj = blockedArray.getJSONObject(i)
                    val phone = SmartMessageAnalyzer.normalizeAddress(obj.optString("phoneNumber", ""))
                    if (phone.isNotBlank()) {
                        blockedNumberDao.blockNumber(
                            BlockedNumberEntity(
                                phoneNumber = phone,
                                reason = obj.optString("reason", "Restored Backup"),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }

            val wordStatsArray = root.optJSONArray("wordStats")
            if (wordStatsArray != null) {
                val stats = mutableListOf<WordStatEntity>()
                for (i in 0 until wordStatsArray.length()) {
                    val obj = wordStatsArray.getJSONObject(i)
                    val word = obj.optString("word", "")
                    if (word.isNotBlank()) {
                        stats.add(
                            WordStatEntity(
                                word = word,
                                hamCount = obj.optInt("hamCount", 0),
                                spamCount = obj.optInt("spamCount", 0)
                            )
                        )
                    }
                }
                if (stats.isNotEmpty()) {
                    wordStatDao.insertOrUpdate(stats)
                    BayesClassifier.invalidateCache()
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun ensureSeeded() {
        BayesClassifier.seedInitialDataIfEmpty(wordStatDao)
    }
}
