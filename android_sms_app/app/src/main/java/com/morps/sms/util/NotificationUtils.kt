package com.morps.sms.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.morps.sms.R
import com.morps.sms.data.local.prefs.AppSettingsManager
import com.morps.sms.data.local.prefs.NotificationPrivacy
import com.morps.sms.receiver.NotificationActionReceiver
import com.morps.sms.ui.MainActivity
import com.morps.sms.ui.screens.ConversationActivity

object NotificationUtils {

    private const val CHANNEL_ID_VIBRATE = "inbox_sms_channel_vibrate"
    private const val CHANNEL_ID_SILENT = "inbox_sms_channel_silent"
    private const val MMS_NOTIFICATION_ID = 9001

    private fun ensureChannel(
        notificationManager: NotificationManager,
        targetChannelId: String,
        vibrate: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                targetChannelId,
                if (vibrate) "Incoming Messages" else "Incoming Messages (Silent)",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications for legitimate personal SMS and OTPs"
                enableVibration(vibrate)
                if (!vibrate) {
                    vibrationPattern = longArrayOf(0)
                }
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    fun showNotification(
        context: Context,
        sender: String,
        displayName: String,
        messageSnippet: String
    ) {
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val settings = AppSettingsManager.getInstance(context)
        val privacy = settings.notificationPrivacy.value
        val vibrate = settings.notificationVibration.value
        val targetChannelId = if (vibrate) CHANNEL_ID_VIBRATE else CHANNEL_ID_SILENT

        ensureChannel(notificationManager, targetChannelId, vibrate)

        val notificationId = sender.hashCode()
        val isFullPrivacy = privacy == NotificationPrivacy.FULL
        val detectedOtp = if (isFullPrivacy && SmartMessageAnalyzer.isSafeOtp(sender, messageSnippet)) {
            SmartMessageAnalyzer.extractOtp(messageSnippet)
        } else {
            null
        }

        // 1. Content Intent: Opens ConversationActivity with raw address key
        val openIntent = Intent(context, ConversationActivity::class.java).apply {
            putExtra(ConversationActivity.EXTRA_SENDER, sender)
            putExtra(ConversationActivity.EXTRA_SENDER_NAME, displayName.takeIf { it != sender })
            putExtra(ConversationActivity.EXTRA_IS_SPAM, false)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // 2. Action: Dedicated Quick Copy OTP (only when privacy allows showing content)
        val copyAction = if (detectedOtp != null) {
            val copyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_COPY_OTP
                putExtra(NotificationActionReceiver.EXTRA_OTP_CODE, detectedOtp)
                putExtra(NotificationActionReceiver.EXTRA_SENDER, sender)
                putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            }
            val copyPendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId + 3,
                copyIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            NotificationCompat.Action.Builder(
                R.drawable.ic_copy_otp,
                "Copy $detectedOtp",
                copyPendingIntent
            ).build()
        } else null

        // 3. Action: Mark as Read
        val markReadIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_MARK_READ
            putExtra(NotificationActionReceiver.EXTRA_SENDER, sender)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val markReadPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId + 1,
            markReadIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val markReadAction = NotificationCompat.Action.Builder(
            R.drawable.ic_mark_read,
            "Mark as read",
            markReadPendingIntent
        ).build()

        // 4. Action: Direct Inline Quick Reply (RemoteInput)
        val remoteInput = RemoteInput.Builder(NotificationActionReceiver.KEY_TEXT_REPLY)
            .setLabel("Reply...")
            .build()

        val replyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_REPLY
            putExtra(NotificationActionReceiver.EXTRA_SENDER, sender)
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId + 2,
            replyIntent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_send_sms,
            "Reply",
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .build()

        val (titleText, contentSnippet) = when (privacy) {
            NotificationPrivacy.FULL -> Pair(displayName, messageSnippet)
            NotificationPrivacy.SENDER_ONLY -> Pair(displayName, "New message received")
            NotificationPrivacy.HIDE -> Pair("Messages", "New message received")
        }

        val person = Person.Builder()
            .setName(titleText)
            .setKey(sender)
            .build()

        val messagingStyle = NotificationCompat.MessagingStyle(person)
            .setConversationTitle(titleText)
            .addMessage(contentSnippet, System.currentTimeMillis(), person)

        val builder = NotificationCompat.Builder(context, targetChannelId)
            .setSmallIcon(R.drawable.ic_message_sms)
            .setContentTitle(titleText)
            .setContentText(contentSnippet)
            .setStyle(messagingStyle)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openPendingIntent)
            .setAutoCancel(true)

        copyAction?.let { builder.addAction(it) }
        builder.addAction(replyAction)
        builder.addAction(markReadAction)

        if (!vibrate) {
            builder.setVibrate(longArrayOf(0))
        }

        notificationManager.notify(notificationId, builder.build())
    }

    fun showMmsUnsupportedNotification(context: Context) {
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val settings = AppSettingsManager.getInstance(context)
        val vibrate = settings.notificationVibration.value
        val targetChannelId = if (vibrate) CHANNEL_ID_VIBRATE else CHANNEL_ID_SILENT
        ensureChannel(notificationManager, targetChannelId, vibrate)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            MMS_NOTIFICATION_ID,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, targetChannelId)
            .setSmallIcon(R.drawable.ic_message_sms)
            .setContentTitle("MMS message received")
            .setContentText("Multimedia/group MMS is not supported yet by MorpsSMS.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openPendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(MMS_NOTIFICATION_ID, notification)
    }
}
