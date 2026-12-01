package com.morps.sms.service

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import com.morps.sms.data.local.AppDatabase
import com.morps.sms.util.SmartMessageAnalyzer
import com.morps.sms.util.SmsSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Required service for Default SMS app qualification in Android.
 * Handles quick response messages when rejecting phone calls via text.
 */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rawPart = intent?.data?.schemeSpecificPart?.substringBefore("?") ?: ""
        val recipient = SmartMessageAnalyzer.normalizeAddress(Uri.decode(rawPart))
        val body = intent?.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: ""

        if (recipient.isNotBlank() && body.isNotBlank()) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val db = AppDatabase.getInstance(applicationContext)
                    SmsSender.sendAndSaveSms(applicationContext, db, recipient, body, -1)
                } finally {
                    stopSelf(startId)
                }
            }
        } else {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}
