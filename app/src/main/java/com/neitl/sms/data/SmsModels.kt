package com.neitl.sms.data

data class RawSmsMessage(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val timestamp: Long,
    val type: Int,
    val read: Boolean,
    val status: Int = -1
)

data class SmsThread(
    val threadId: Long,
    val address: String,
    val normalizedAddress: String,
    val contactName: String?,
    val snippet: String,
    val lastTimestamp: Long,
    val unreadCount: Int,
    val messageCount: Int
) {
    val displayName: String
        get() = contactName?.takeIf { it.isNotBlank() } ?: address
}

data class SmsMessage(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val timestamp: Long,
    val type: Int,
    val read: Boolean,
    val status: Int
) {
    val isIncoming: Boolean
        get() = type == TYPE_INBOX

    val isFailed: Boolean
        get() = type == TYPE_FAILED

    val isSending: Boolean
        get() = type == TYPE_OUTBOX || type == TYPE_QUEUED

    companion object {
        const val TYPE_INBOX = 1
        const val TYPE_SENT = 2
        const val TYPE_DRAFT = 3
        const val TYPE_OUTBOX = 4
        const val TYPE_FAILED = 5
        const val TYPE_QUEUED = 6

        const val STATUS_NONE = -1
        const val STATUS_COMPLETE = 0
        const val STATUS_PENDING = 32
        const val STATUS_FAILED = 64
    }
}

data class ContactInfo(
    val name: String,
    val number: String,
    val normalizedNumber: String,
    val matchKey: String
)

data class ParsedSmsUri(
    val recipients: List<String>,
    val body: String?
) {
    val primaryRecipient: String?
        get() = recipients.firstOrNull()
}
