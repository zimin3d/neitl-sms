package com.neitl.sms.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import com.neitl.sms.data.SmsRepository
import com.neitl.sms.util.SmsUtils
import java.util.concurrent.Executors

class HeadlessSmsSendService : Service() {

    private val executor = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val parsed = SmsUtils.parseSmsUri(intent.dataString)
        val message = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
            ?: parsed.body?.takeIf { it.isNotBlank() }
        val recipients = parsed.recipients

        if (recipients.isEmpty() || message.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val appContext = applicationContext
        executor.execute {
            try {
                for (recipient in recipients) {
                    SmsRepository.sendSms(appContext, recipient, message)
                }
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
