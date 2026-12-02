package com.neitl.sms.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.neitl.sms.data.SmsRepository
import com.neitl.sms.notification.SmsNotifier

class MmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val appContext = context.applicationContext
        SmsNotifier.notifyIncomingMms(appContext)
        SmsRepository.notifySmsUpdated(appContext)
    }
}
