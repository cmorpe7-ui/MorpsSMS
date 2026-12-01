package com.morps.sms.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.morps.sms.data.local.AppDatabase
import com.morps.sms.data.local.prefs.AppSettingsManager
import com.morps.sms.data.local.prefs.NotificationPrivacy
import com.morps.sms.data.repository.SmsRepository
import com.morps.sms.util.ContactUtils
import com.morps.sms.util.NotificationUtils
import com.morps.sms.util.SmartMessageAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Intercepts incoming SMS when this app is the Default SMS App.
 * Evaluates the message with on-device Bayesian model.
 * If spam: silently saves to the 'Spam & Filter' tab (No notification sound).
 * If ham: saves to Inbox and shows notification.
 */
class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val fullBody = messages.joinToString("") { it.messageBody ?: "" }
        val rawSender = messages.firstOrNull()?.originatingAddress ?: "Unknown"
        val sender = SmartMessageAnalyzer.normalizeAddress(rawSender).ifBlank { "Unknown" }
        val subId = intent.getIntExtra(
            "subscription",
            intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1)
        )

        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = AppDatabase.getInstance(context)
                val repository = SmsRepository(db, context)

                // 1. Check if contact is whitelisted & resolve contact details
                val contactDetails = ContactUtils.getContactDetails(context, sender)
                val isContact = contactDetails.isContact
                val contactName = contactDetails.name
                val photoUri = contactDetails.photoUri

                val rawTimestamp = messages.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
                val timestamp = if (rawTimestamp in 1L..99999999999L) rawTimestamp * 1000L else if (rawTimestamp > 0) rawTimestamp else System.currentTimeMillis()

                // 2. Classify and Save
                val savedMessage = repository.saveIncomingMessage(
                    sender = sender,
                    senderName = contactName,
                    body = fullBody,
                    isContact = isContact,
                    contactPhotoUri = photoUri,
                    timestamp = timestamp,
                    subId = subId
                )

                // 3. If legitimate (Ham): write to Android system provider, copy safe OTP if privacy allows, and notify
                if (!savedMessage.isSpam) {
                    try {
                        val values = android.content.ContentValues().apply {
                            put(Telephony.Sms.ADDRESS, sender)
                            put(Telephony.Sms.BODY, fullBody)
                            put(Telephony.Sms.DATE, savedMessage.timestamp)
                            put(Telephony.Sms.DATE_SENT, System.currentTimeMillis())
                            put(Telephony.Sms.READ, 0)
                            put(Telephony.Sms.SEEN, 0)
                            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                            if (subId != -1) {
                                put(Telephony.Sms.SUBSCRIPTION_ID, subId)
                            }
                        }
                        context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
                    } catch (_: Exception) {
                        // Handled safely
                    }

                    val privacy = AppSettingsManager.getInstance(context).notificationPrivacy.value
                    val otp = if (privacy == NotificationPrivacy.FULL && SmartMessageAnalyzer.isSafeOtp(sender, fullBody)) {
                        SmartMessageAnalyzer.extractOtp(fullBody)
                    } else {
                        null
                    }
                    if (otp != null) {
                        try {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            val clip = android.content.ClipData.newPlainText("OTP Code", otp)
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                clip.description.extras = android.os.PersistableBundle().apply {
                                    putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                                }
                            }
                            clipboard.setPrimaryClip(clip)
                        } catch (_: Exception) {
                            // Handled safely if background clipboard is restricted by OS
                        }
                    }

                    val displayName = contactName ?: sender
                    NotificationUtils.showNotification(context, sender, displayName, fullBody)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
