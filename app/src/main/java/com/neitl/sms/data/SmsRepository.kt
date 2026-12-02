package com.neitl.sms.data

import android.Manifest
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.neitl.sms.receiver.SmsSentReceiver
import com.neitl.sms.util.SmsUtils

object SmsRepository {

    const val ACTION_SMS_UPDATED = "com.neitl.sms.ACTION_SMS_UPDATED"
    private const val CONTACTS_CACHE_TTL_MS = 60_000L
    private const val MAX_THREAD_SCAN_ROWS = 2000
    private const val MAX_MESSAGES_PER_THREAD = 200

    @Volatile
    private var cachedContactMap: Map<String, String>? = null

    @Volatile
    private var cachedContactMapTimeMs: Long = 0L

    fun invalidateContactsCache() {
        cachedContactMap = null
        cachedContactMapTimeMs = 0L
    }

    fun notifySmsUpdated(context: Context) {
        val intent = Intent(ACTION_SMS_UPDATED).apply {
            setPackage(context.packageName)
        }
        context.sendBroadcast(intent)
    }

    fun hasReadSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasSendSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasReadContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun loadContacts(context: Context): List<ContactInfo> {
        if (!hasReadContactsPermission(context)) return emptyList()
        val result = ArrayList<ContactInfo>()
        val seen = HashSet<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val number = cursor.getString(numIdx)?.trim().orEmpty()
                    val norm = SmsUtils.normalizePhone(number)
                    val key = SmsUtils.phoneMatchKey(number)
                    if (name.isNotEmpty() && key.isNotEmpty() && seen.add("$name|$key")) {
                        result.add(ContactInfo(name, number, norm, key))
                    }
                }
            }
        } catch (_: Exception) {
            // Return whatever we collected
        }
        return result
    }

    fun loadContactNameMap(context: Context, forceRefresh: Boolean = false): Map<String, String> {
        if (!hasReadContactsPermission(context)) return emptyMap()
        val now = System.currentTimeMillis()
        val cached = cachedContactMap
        if (!forceRefresh && cached != null && (now - cachedContactMapTimeMs) < CONTACTS_CACHE_TTL_MS) {
            return cached
        }
        val map = HashMap<String, String>()
        for (c in loadContacts(context)) {
            if (!map.containsKey(c.matchKey)) {
                map[c.matchKey] = c.name
            }
        }
        cachedContactMap = map
        cachedContactMapTimeMs = now
        return map
    }

    fun resolveContactName(context: Context, address: String): String? {
        if (!hasReadContactsPermission(context) || address.isBlank()) return null
        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(address)
        )
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun loadThreads(context: Context): List<SmsThread> {
        if (!hasReadSmsPermission(context)) return emptyList()
        val contactMap = loadContactNameMap(context)
        val raw = ArrayList<RawSmsMessage>()
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ,
            Telephony.Sms.STATUS
        )
        try {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val tidIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)
                val statusIdx = cursor.getColumnIndex(Telephony.Sms.STATUS)

                while (cursor.moveToNext() && raw.size < MAX_THREAD_SCAN_ROWS) {
                    val address = cursor.getString(addrIdx)?.trim().orEmpty()
                    if (address.isEmpty()) continue
                    raw.add(
                        RawSmsMessage(
                            id = cursor.getLong(idIdx),
                            threadId = cursor.getLong(tidIdx),
                            address = address,
                            body = cursor.getString(bodyIdx).orEmpty(),
                            timestamp = cursor.getLong(dateIdx),
                            type = cursor.getInt(typeIdx),
                            read = cursor.getInt(readIdx) != 0,
                            status = if (statusIdx >= 0) cursor.getInt(statusIdx) else SmsMessage.STATUS_NONE
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }

        return SmsUtils.groupMessagesIntoThreads(raw) { matchKey -> contactMap[matchKey] }
    }

    fun loadMessages(context: Context, threadId: Long, address: String): List<SmsMessage> {
        if (!hasReadSmsPermission(context)) return emptyList()
        val result = ArrayList<SmsMessage>()
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ,
            Telephony.Sms.STATUS
        )

        val useThreadId = threadId > 0L
        val selection = if (useThreadId) "${Telephony.Sms.THREAD_ID} = ?" else null
        val selectionArgs = if (useThreadId) arrayOf(threadId.toString()) else null
        val targetKey = SmsUtils.phoneMatchKey(address)

        try {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${Telephony.Sms.DATE} DESC, ${Telephony.Sms._ID} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val tidIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)
                val statusIdx = cursor.getColumnIndex(Telephony.Sms.STATUS)

                while (cursor.moveToNext() && result.size < MAX_MESSAGES_PER_THREAD) {
                    val rowAddr = cursor.getString(addrIdx)?.trim().orEmpty()
                    if (!useThreadId && targetKey.isNotEmpty() && SmsUtils.phoneMatchKey(rowAddr) != targetKey) {
                        continue
                    }
                    result.add(
                        SmsMessage(
                            id = cursor.getLong(idIdx),
                            threadId = cursor.getLong(tidIdx),
                            address = rowAddr,
                            body = cursor.getString(bodyIdx).orEmpty(),
                            timestamp = cursor.getLong(dateIdx),
                            type = cursor.getInt(typeIdx),
                            read = cursor.getInt(readIdx) != 0,
                            status = if (statusIdx >= 0) cursor.getInt(statusIdx) else SmsMessage.STATUS_NONE
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        result.reverse()
        return result
    }

    fun resolveThreadId(context: Context, address: String): Long {
        if (!hasReadSmsPermission(context) || address.isBlank()) return -1L
        return try {
            Telephony.Threads.getOrCreateThreadId(context, address)
        } catch (_: Exception) {
            // Fallback: scan existing threads
            val key = SmsUtils.phoneMatchKey(address)
            loadThreads(context).firstOrNull { SmsUtils.phoneMatchKey(it.address) == key }?.threadId ?: -1L
        }
    }

    fun insertIncomingSms(
        context: Context,
        address: String,
        body: String,
        timestamp: Long
    ): Pair<Uri?, Long> {
        if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
            return null to -1L
        }
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, timestamp)
            put(Telephony.Sms.DATE_SENT, timestamp)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
        }
        return try {
            val uri = context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
            val threadId = if (uri != null) queryThreadIdForUri(context, uri) else -1L
            uri to threadId
        } catch (_: Exception) {
            null to -1L
        }
    }

    fun sendSms(context: Context, address: String, body: String): Result<Uri?> {
        val cleanAddress = address.trim()
        val cleanBody = body.trim()
        if (cleanAddress.isEmpty() || cleanBody.isEmpty()) {
            return Result.failure(IllegalArgumentException("Пустой адрес или текст"))
        }
        if (!hasSendSmsPermission(context)) {
            return Result.failure(SecurityException("Нет разрешения SEND_SMS"))
        }

        val isDefault = DefaultSmsHelper.isDefaultSmsApp(context)
        val insertedUri: Uri? = if (isDefault) {
            try {
                val values = ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, cleanAddress)
                    put(Telephony.Sms.BODY, cleanBody)
                    put(Telephony.Sms.DATE, System.currentTimeMillis())
                    put(Telephony.Sms.READ, 1)
                    put(Telephony.Sms.SEEN, 1)
                    put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
                    put(Telephony.Sms.STATUS, SmsMessage.STATUS_PENDING)
                }
                context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }

        return try {
            val smsManager = getSmsManager(context)
            val parts = smsManager.divideMessage(cleanBody)
            val reqBase = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
            val sentIntents = ArrayList<PendingIntent>(parts.size)
            val deliveryIntents = ArrayList<PendingIntent>(parts.size)

            for (i in parts.indices) {
                val sentIntent = Intent(context, SmsSentReceiver::class.java).apply {
                    action = SmsSentReceiver.ACTION_SMS_SENT
                    putExtra(SmsSentReceiver.EXTRA_MESSAGE_URI, insertedUri?.toString())
                }
                sentIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        reqBase + i,
                        sentIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )

                val deliveryIntent = Intent(context, SmsSentReceiver::class.java).apply {
                    action = SmsSentReceiver.ACTION_SMS_DELIVERED
                    putExtra(SmsSentReceiver.EXTRA_MESSAGE_URI, insertedUri?.toString())
                }
                deliveryIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        reqBase + 1000 + i,
                        deliveryIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
            }

            smsManager.sendMultipartTextMessage(
                cleanAddress,
                null,
                parts,
                sentIntents,
                deliveryIntents
            )
            notifySmsUpdated(context)
            Result.success(insertedUri)
        } catch (e: Exception) {
            if (insertedUri != null && isDefault) {
                markMessageFailed(context, insertedUri)
            }
            Result.failure(e)
        }
    }

    fun markMessageFailed(context: Context, uri: Uri) {
        if (!DefaultSmsHelper.isDefaultSmsApp(context)) return
        try {
            val values = ContentValues().apply {
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED)
                put(Telephony.Sms.STATUS, SmsMessage.STATUS_FAILED)
            }
            context.contentResolver.update(uri, values, null, null)
            notifySmsUpdated(context)
        } catch (_: Exception) {
            // Ignored
        }
    }

    fun markMessageDelivered(context: Context, uri: Uri) {
        if (!DefaultSmsHelper.isDefaultSmsApp(context)) return
        try {
            val values = ContentValues().apply {
                put(Telephony.Sms.STATUS, SmsMessage.STATUS_COMPLETE)
            }
            context.contentResolver.update(uri, values, null, null)
            notifySmsUpdated(context)
        } catch (_: Exception) {
            // Ignored
        }
    }

    fun markThreadRead(context: Context, threadId: Long, address: String) {
        if (!DefaultSmsHelper.isDefaultSmsApp(context)) return
        val values = ContentValues().apply {
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
        try {
            if (threadId > 0L) {
                context.contentResolver.update(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    values,
                    "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0",
                    arrayOf(threadId.toString())
                )
            } else if (address.isNotBlank()) {
                context.contentResolver.update(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    values,
                    "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.READ} = 0",
                    arrayOf(address)
                )
            }
            notifySmsUpdated(context)
        } catch (_: Exception) {
            // Ignored
        }
    }

    private fun queryThreadIdForUri(context: Context, uri: Uri): Long {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(Telephony.Sms.THREAD_ID),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else -1L
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    @Suppress("DEPRECATION")
    private fun getSmsManager(context: Context): SmsManager {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
        } else {
            SmsManager.getDefault()
        }
    }
}
