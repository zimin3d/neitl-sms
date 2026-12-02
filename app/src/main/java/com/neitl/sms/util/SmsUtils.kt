package com.neitl.sms.util

import com.neitl.sms.data.ParsedSmsUri
import com.neitl.sms.data.RawSmsMessage
import com.neitl.sms.data.SmsMessage
import com.neitl.sms.data.SmsThread
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object SmsUtils {

    const val MAX_BODY_LENGTH = 4000
    const val MAX_RECIPIENTS = 20

    fun sanitizeBody(raw: String?, maxLength: Int = MAX_BODY_LENGTH): String {
        if (raw.isNullOrEmpty()) return ""
        val trimmed = raw.trim()
        return if (trimmed.length <= maxLength) trimmed else trimmed.substring(0, maxLength)
    }

    fun capRecipients(recipients: List<String>, maxCount: Int = MAX_RECIPIENTS): List<String> {
        if (recipients.isEmpty() || maxCount <= 0) return emptyList()
        return recipients.asSequence()
            .map { normalizePhone(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(maxCount)
            .toList()
    }

    /**
     * Normalizes a phone number or sender ID.
     * - If the input contains letters (alphanumeric sender like "Sberbank", "MTS"), returns trimmed string.
     * - Otherwise preserves a single leading '+' and ASCII digits 0-9 (plus '*' / '#' for short codes).
     */
    fun normalizePhone(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.any { it.isLetter() }) return trimmed

        val sb = StringBuilder(trimmed.length)
        for (ch in trimmed) {
            when {
                ch == '+' && sb.isEmpty() -> sb.append('+')
                ch in '0'..'9' -> sb.append(ch)
                ch == '*' || ch == '#' -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Returns a canonical key for matching phone numbers across contacts and threads.
     * Normalizes Russian 11-digit numbers starting with 8 or +7 to "+7XXXXXXXXXX".
     * Alphanumeric sender IDs are lowercased.
     */
    fun phoneMatchKey(raw: String): String {
        val norm = normalizePhone(raw)
        if (norm.isEmpty()) return ""
        if (norm.any { it.isLetter() }) return norm.lowercase(Locale.ROOT)

        val digits = digitsOnly(norm)
        if (digits.length == 11 && (digits.startsWith("8") || digits.startsWith("7"))) {
            return "+7${digits.substring(1)}"
        }
        if (digits.length == 10 && !norm.startsWith("+")) {
            return "+7$digits"
        }
        return norm
    }

    fun digitsOnly(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch in '0'..'9') sb.append(ch)
        }
        return sb.toString()
    }

    /**
     * Formats phone numbers into a clean monospace-friendly representation.
     * Preserves alphanumeric sender IDs and short codes.
     */
    fun formatPhone(raw: String): String {
        val norm = normalizePhone(raw)
        if (norm.isEmpty()) return raw.trim()
        if (norm.any { it.isLetter() } || norm.contains('*') || norm.contains('#')) return norm

        val digits = digitsOnly(norm)
        if (norm.startsWith("+7") && digits.length == 11) {
            return "+7 ${digits.substring(1, 4)} ${digits.substring(4, 7)}-${digits.substring(7, 9)}-${digits.substring(9, 11)}"
        }
        if (norm.startsWith("8") && digits.length == 11) {
            return "8 ${digits.substring(1, 4)} ${digits.substring(4, 7)}-${digits.substring(7, 9)}-${digits.substring(9, 11)}"
        }
        if (digits.length == 10 && !norm.startsWith("+")) {
            return "${digits.substring(0, 3)} ${digits.substring(3, 6)}-${digits.substring(6, 8)}-${digits.substring(8, 10)}"
        }
        return norm
    }

    /**
     * Parses `sms:`, `smsto:`, `mms:`, `mmsto:` URIs into recipients and optional body.
     * Supports multiple recipients separated by `,` or `;` and `?body=...` query parameter.
     */
    fun parseSmsUri(uriString: String?): ParsedSmsUri {
        if (uriString.isNullOrBlank()) return ParsedSmsUri(emptyList(), null)
        val trimmed = uriString.trim()
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 0) return ParsedSmsUri(emptyList(), null)

        val scheme = trimmed.substring(0, colonIdx).lowercase(Locale.ROOT)
        if (scheme !in setOf("sms", "smsto", "mms", "mmsto")) {
            return ParsedSmsUri(emptyList(), null)
        }

        val ssp = trimmed.substring(colonIdx + 1)
        val qIdx = ssp.indexOf('?')
        val recipientPart = (if (qIdx >= 0) ssp.substring(0, qIdx) else ssp).removePrefix("//")
        val queryPart = if (qIdx >= 0) ssp.substring(qIdx + 1) else null

        val recipients = recipientPart
            .split(',', ';')
            .map { decodeUrlSafe(it).trim() }
            .map { normalizePhone(it) }
            .filter { it.isNotEmpty() }
            .distinct()

        var body: String? = null
        if (!queryPart.isNullOrEmpty()) {
            for (pair in queryPart.split('&')) {
                val eqIdx = pair.indexOf('=')
                if (eqIdx > 0) {
                    val key = decodeUrlSafe(pair.substring(0, eqIdx)).lowercase(Locale.ROOT)
                    if (key == "body" || key == "sms_body") {
                        body = decodeUrlSafe(pair.substring(eqIdx + 1))
                        break
                    }
                }
            }
        }

        return ParsedSmsUri(recipients = recipients, body = body)
    }

    private fun decodeUrlSafe(value: String): String {
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            value
        }
    }

    /**
     * Groups raw SMS messages into conversation threads sorted by latest timestamp descending.
     * Groups by [RawSmsMessage.threadId] when > 0, otherwise falls back to [phoneMatchKey].
     */
    fun groupMessagesIntoThreads(
        messages: List<RawSmsMessage>,
        contactNameLookup: (String) -> String? = { null }
    ): List<SmsThread> {
        if (messages.isEmpty()) return emptyList()

        val grouped = LinkedHashMap<String, MutableList<RawSmsMessage>>()
        for (msg in messages) {
            val key = if (msg.threadId > 0L) {
                "tid:${msg.threadId}"
            } else {
                val mk = phoneMatchKey(msg.address)
                if (mk.isNotEmpty()) "addr:$mk" else "id:${msg.id}"
            }
            grouped.getOrPut(key) { ArrayList() }.add(msg)
        }

        val threads = ArrayList<SmsThread>(grouped.size)
        for ((_, list) in grouped) {
            val latest = list.maxWithOrNull(compareBy<RawSmsMessage> { it.timestamp }.thenBy { it.id }) ?: continue
            val address = latest.address.ifBlank { list.firstOrNull { it.address.isNotBlank() }?.address.orEmpty() }
            val normalized = normalizePhone(address)
            val unread = list.count { !it.read && it.type == SmsMessage.TYPE_INBOX }
            val contactName = contactNameLookup(phoneMatchKey(address))

            threads.add(
                SmsThread(
                    threadId = latest.threadId,
                    address = address,
                    normalizedAddress = normalized,
                    contactName = contactName,
                    snippet = truncateSnippet(latest.body),
                    lastTimestamp = latest.timestamp,
                    unreadCount = unread,
                    messageCount = list.size
                )
            )
        }

        threads.sortWith(compareByDescending<SmsThread> { it.lastTimestamp }.thenByDescending { it.threadId })
        return threads
    }

    fun truncateSnippet(body: String, maxLen: Int = 72): String {
        val singleLine = body.replace('\n', ' ').replace('\r', ' ').replace(Regex("\\s+"), " ").trim()
        if (singleLine.length <= maxLen) return singleLine
        if (maxLen <= 1) return singleLine.take(maxLen)
        return singleLine.substring(0, maxLen - 1).trimEnd() + "…"
    }

    /**
     * Compact Russian relative timestamp for thread list.
     */
    fun formatRelativeTime(timestampMillis: Long, nowMillis: Long): String {
        val diff = nowMillis - timestampMillis
        if (diff < 0L) {
            return SimpleDateFormat("dd.MM HH:mm", Locale.US).format(Date(timestampMillis))
        }
        val mins = diff / 60_000L
        if (mins < 1L) return "сейчас"
        if (mins < 60L) return "${mins}м"

        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val msgCal = Calendar.getInstance().apply { timeInMillis = timestampMillis }

        val sameDay = nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
        if (sameDay) {
            return SimpleDateFormat("HH:mm", Locale.US).format(Date(timestampMillis))
        }

        val yesterdayCal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val isYesterday = yesterdayCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            yesterdayCal.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
        if (isYesterday) return "вчера"

        val sameYear = nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR)
        val pattern = if (sameYear) "dd.MM" else "dd.MM.yy"
        return SimpleDateFormat(pattern, Locale.US).format(Date(timestampMillis))
    }

    /**
     * Timestamp shown inside a chat bubble.
     */
    fun formatMessageTime(timestampMillis: Long, nowMillis: Long): String {
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val msgCal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val sameDay = nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
        val pattern = if (sameDay) "HH:mm" else "dd.MM HH:mm"
        return SimpleDateFormat(pattern, Locale.US).format(Date(timestampMillis))
    }
}
