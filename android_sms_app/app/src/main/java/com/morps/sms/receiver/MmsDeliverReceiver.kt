package com.morps.sms.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.morps.sms.util.NotificationUtils

/**
 * Required component for Default SMS app qualification in Android.
 * Handles WAP_PUSH_DELIVER intents for MMS.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        NotificationUtils.showMmsUnsupportedNotification(context)
    }
}
