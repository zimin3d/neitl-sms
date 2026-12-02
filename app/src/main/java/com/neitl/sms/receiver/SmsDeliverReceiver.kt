package com.neitl.sms.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.neitl.sms.data.SmsRepository
import com.neitl.sms.notification.SmsNotifier
import java.util.concurrent.Executors

class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        // Merge multipart SMS segments grouped by originating address
        data class MergedSms(val body: StringBuilder, var timestamp: Long)
        val merged = LinkedHashMap<String, MergedSms>()
        for (sms in messages) {
            val address = sms.displayOriginatingAddress?.takeIf { it.isNotBlank() }
                ?: sms.originatingAddress?.takeIf { it.isNotBlank() }
                ?: continue
            val partBody = sms.displayMessageBody ?: sms.messageBody ?: ""
            val ts = if (sms.timestampMillis > 0L) sms.timestampMillis else System.currentTimeMillis()
            val entry = merged.getOrPut(address) { MergedSms(StringBuilder(), ts) }
            entry.body.append(partBody)
            if (ts > entry.timestamp) entry.timestamp = ts
        }

        if (merged.isEmpty()) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        executor.execute {
            try {
                for ((address, data) in merged) {
                    val fullBody = data.body.toString()
                    val (_, threadId) = SmsRepository.insertIncomingSms(
                        context = appContext,
                        address = address,
                        body = fullBody,
                        timestamp = data.timestamp
                    )
                    val contactName = SmsRepository.resolveContactName(appContext, address)
                    SmsNotifier.notifyIncomingSms(
                        context = appContext,
                        address = address,
                        contactName = contactName,
                        body = fullBody,
                        threadId = threadId
                    )
                }
                SmsRepository.notifySmsUpdated(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val executor = Executors.newSingleThreadExecutor()
    }
}
