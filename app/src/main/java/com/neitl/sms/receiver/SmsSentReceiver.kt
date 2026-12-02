package com.neitl.sms.receiver

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.neitl.sms.data.SmsRepository
import java.util.concurrent.Executors

class SmsSentReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val uriString = intent.getStringExtra(EXTRA_MESSAGE_URI) ?: return
        val uri = try {
            Uri.parse(uriString)
        } catch (_: Exception) {
            return
        }
        val action = intent.action ?: return
        val code = resultCode
        val appContext = context.applicationContext
        val pendingResult = goAsync()

        executor.execute {
            try {
                when (action) {
                    ACTION_SMS_SENT -> {
                        if (code != Activity.RESULT_OK) {
                            SmsRepository.markMessageFailed(appContext, uri)
                        } else {
                            SmsRepository.notifySmsUpdated(appContext)
                        }
                    }
                    ACTION_SMS_DELIVERED -> {
                        if (code == Activity.RESULT_OK) {
                            SmsRepository.markMessageDelivered(appContext, uri)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_SMS_SENT = "com.neitl.sms.ACTION_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.neitl.sms.ACTION_SMS_DELIVERED"
        const val EXTRA_MESSAGE_URI = "extra_message_uri"

        private val executor = Executors.newSingleThreadExecutor()
    }
}
