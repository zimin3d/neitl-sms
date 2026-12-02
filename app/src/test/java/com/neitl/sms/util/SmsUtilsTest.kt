package com.neitl.sms.util

import com.neitl.sms.data.RawSmsMessage
import com.neitl.sms.data.SmsMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SmsUtilsTest {

    @Test
    fun normalizePhone_preservesLeadingPlusAndDigits() {
        assertEquals("+79991234567", SmsUtils.normalizePhone(" +7 (999) 123-45-67 "))
        assertEquals("89991234567", SmsUtils.normalizePhone("8-999-123-45-67"))
        assertEquals("900", SmsUtils.normalizePhone(" 900 "))
        assertEquals("*100#", SmsUtils.normalizePhone("*100#"))
        assertEquals("Sberbank", SmsUtils.normalizePhone("  Sberbank  "))
        assertEquals("", SmsUtils.normalizePhone("   "))
    }

    @Test
    fun phoneMatchKey_unifiesRussianEightAndPlusSeven() {
        assertEquals("+79991234567", SmsUtils.phoneMatchKey("8 (999) 123-45-67"))
        assertEquals("+79991234567", SmsUtils.phoneMatchKey("+7 999 123-45-67"))
        assertEquals("+79991234567", SmsUtils.phoneMatchKey("9991234567"))
        assertEquals("sberbank", SmsUtils.phoneMatchKey("Sberbank"))
        assertEquals("900", SmsUtils.phoneMatchKey("900"))
    }

    @Test
    fun formatPhone_formatsRussianAndPreservesAlphanumeric() {
        assertEquals("+7 999 123-45-67", SmsUtils.formatPhone("+79991234567"))
        assertEquals("8 999 123-45-67", SmsUtils.formatPhone("89991234567"))
        assertEquals("999 123-45-67", SmsUtils.formatPhone("9991234567"))
        assertEquals("Sberbank", SmsUtils.formatPhone("Sberbank"))
        assertEquals("900", SmsUtils.formatPhone("900"))
    }

    @Test
    fun parseSmsUri_handlesSchemesRecipientsAndEncodedBody() {
        val simple = SmsUtils.parseSmsUri("smsto:+79991234567?body=%D0%9F%D1%80%D0%B8%D0%B2%D0%B5%D1%82%20%D0%BC%D0%B8%D1%80")
        assertEquals(listOf("+79991234567"), simple.recipients)
        assertEquals("+79991234567", simple.primaryRecipient)
        assertEquals("Привет мир", simple.body)

        val multi = SmsUtils.parseSmsUri("sms:+79991112233;89994445566")
        assertEquals(listOf("+79991112233", "89994445566"), multi.recipients)
        assertNull(multi.body)

        val mms = SmsUtils.parseSmsUri("mmsto:900?sms_body=Balance")
        assertEquals(listOf("900"), mms.recipients)
        assertEquals("Balance", mms.body)

        val invalid = SmsUtils.parseSmsUri("https://example.com")
        assertTrue(invalid.recipients.isEmpty())
        assertNull(invalid.body)

        val empty = SmsUtils.parseSmsUri(null)
        assertTrue(empty.recipients.isEmpty())
        assertNull(empty.body)
    }

    @Test
    fun groupMessagesIntoThreads_groupsCountsUnreadAndSortsDescending() {
        val messages = listOf(
            RawSmsMessage(1, 10, "+79991112233", "Old msg", 1000L, SmsMessage.TYPE_INBOX, read = true),
            RawSmsMessage(2, 10, "+79991112233", "New unread 1", 3000L, SmsMessage.TYPE_INBOX, read = false),
            RawSmsMessage(3, 10, "+79991112233", "Sent reply", 4000L, SmsMessage.TYPE_SENT, read = false),
            RawSmsMessage(4, 20, "900", "Code: 1234\nDo not share", 5000L, SmsMessage.TYPE_INBOX, read = false),
            RawSmsMessage(5, 0, "8 (999) 555-66-77", "No tid 1", 2000L, SmsMessage.TYPE_INBOX, read = true),
            RawSmsMessage(6, 0, "+79995556677", "No tid 2", 2500L, SmsMessage.TYPE_INBOX, read = false)
        )

        val contacts = mapOf("+79991112233" to "Алексей")
        val threads = SmsUtils.groupMessagesIntoThreads(messages) { contacts[it] }

        assertEquals(3, threads.size)

        // Newest first: thread 20 ("900", ts=5000)
        assertEquals(20L, threads[0].threadId)
        assertEquals("900", threads[0].address)
        assertEquals("Code: 1234 Do not share", threads[0].snippet)
        assertEquals(1, threads[0].unreadCount)

        // Second: thread 10 ("+79991112233", ts=4000), only INBOX unread counted (msg #2, not SENT #3)
        assertEquals(10L, threads[1].threadId)
        assertEquals("Алексей", threads[1].contactName)
        assertEquals("Sent reply", threads[1].snippet)
        assertEquals(1, threads[1].unreadCount)
        assertEquals(3, threads[1].messageCount)

        // Third: fallback grouped by normalized address (89995556677 & +79995556677 -> same thread)
        assertEquals(0L, threads[2].threadId)
        assertEquals("No tid 2", threads[2].snippet)
        assertEquals(1, threads[2].unreadCount)
        assertEquals(2, threads[2].messageCount)
    }

    @Test
    fun formatRelativeTime_formatsRangesCleanly() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 2, 15, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        assertEquals("сейчас", SmsUtils.formatRelativeTime(now - 20_000L, now))
        assertEquals("12м", SmsUtils.formatRelativeTime(now - 12 * 60_000L, now))

        val earlierToday = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 2, 9, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals("09:15", SmsUtils.formatRelativeTime(earlierToday, now))

        val yesterday = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 1, 18, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals("вчера", SmsUtils.formatRelativeTime(yesterday, now))

        val olderSameYear = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 10, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals("10.11", SmsUtils.formatRelativeTime(olderSameYear, now))
    }

    @Test
    fun truncateSnippet_collapsesWhitespaceAndEllipsizes() {
        assertEquals("Привет мир", SmsUtils.truncateSnippet("  Привет\n\n  мир  ", 50))
        val long = "a".repeat(100)
        val truncated = SmsUtils.truncateSnippet(long, 20)
        assertEquals(20, truncated.length)
        assertTrue(truncated.endsWith("…"))
    }

    @Test
    fun sanitizeBodyAndCapRecipients_enforceLimits() {
        val huge = "x".repeat(5000)
        assertEquals(SmsUtils.MAX_BODY_LENGTH, SmsUtils.sanitizeBody(huge).length)
        assertEquals("", SmsUtils.sanitizeBody("   "))
        assertEquals("", SmsUtils.sanitizeBody(null))

        val many = (1..35).map { "+799900000${it.toString().padStart(2, '0')}" }
        val capped = SmsUtils.capRecipients(many)
        assertEquals(SmsUtils.MAX_RECIPIENTS, capped.size)
        assertEquals("+79990000001", capped.first())
    }
}
