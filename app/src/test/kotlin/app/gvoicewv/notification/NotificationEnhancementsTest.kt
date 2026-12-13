package app.gvoicewv.notification

import app.gvoicewv.account.Account
import app.gvoicewv.contacts.ContactLookupHelper
import app.gvoicewv.intent.ConversationShortcutManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationEnhancementsTest {
    @Before
    fun setUp() {
        ConversationHistoryCache.clearAll()
    }

    @After
    fun tearDown() {
        ConversationHistoryCache.clearAll()
    }

    @Test
    fun `account channel IDs and groups isolate non-default accounts`() {
        assertEquals("gv_group_acct_1", NotificationChannels.groupIdFor("acct_1"))
        assertEquals("gv_group_acct:1", NotificationChannels.groupIdFor("acct:1"))
        assertEquals(
            NotificationChannels.CHANNEL_MESSAGES,
            NotificationChannels.accountChannelId(null, NotificationChannels.CHANNEL_MESSAGES),
        )
        assertEquals(
            NotificationChannels.CHANNEL_MESSAGES,
            NotificationChannels.accountChannelId(Account.DEFAULT_ID, NotificationChannels.CHANNEL_MESSAGES),
        )
        assertEquals(
            "acct_work_1_${NotificationChannels.CHANNEL_MESSAGES}",
            NotificationChannels.accountChannelId("work_1", NotificationChannels.CHANNEL_MESSAGES),
        )
    }

    @Test
    fun `missed call heuristic detects missed calls and extracts phone numbers`() {
        assertTrue(NotificationBridgeParser.isMissedCall("Missed call", "From (650) 555-0123", requireInteraction = false))
        assertFalse(NotificationBridgeParser.isMissedCall("Alice", "Running 5 minutes late", requireInteraction = false))

        val parsed = NotificationBridgeParser.parse(
            """{"type":"show","notifKey":"mc_1","title":"Missed call from +1 650-555-0199","body":"Tap to view","tag":"mc_1","requireInteraction":false}"""
        )
        assertTrue(parsed is BridgeIncomingAction.ShowNotification)
        val show = parsed as BridgeIncomingAction.ShowNotification
        assertTrue(show.isMissedCall)
        assertEquals("+16505550199", show.phoneNumber)

        assertNull(NotificationBridgeParser.extractPhoneNumber("Alice", "Meet at 5"))
    }

    @Test
    fun `conversation history cache stacks replies, dedupes within 5s, caps at 6, and clears per thread`() {
        val t0 = 10_000L
        ConversationHistoryCache.recordIncoming("a1", "t1", "Alice", "Hello", t0)
        // Duplicate within 5 seconds (inclusive) is ignored.
        ConversationHistoryCache.recordIncoming("a1", "t1", "Alice", "Hello", t0 + 5_000L)
        assertEquals(1, ConversationHistoryCache.messagesFor("a1", "t1").size)

        // Identical text strictly after 5 seconds is kept.
        ConversationHistoryCache.recordIncoming("a1", "t1", "Alice", "Hello", t0 + 5_001L)
        ConversationHistoryCache.recordOutgoingReply("a1", "t1", "Me", "Hi there!", t0 + 6_000L)

        val msgs = ConversationHistoryCache.messagesFor("a1", "t1")
        assertEquals(3, msgs.size)
        assertFalse(msgs[0].isSelf)
        assertTrue(msgs[2].isSelf)

        // Adding 5 more caps thread at 6 most recent messages.
        repeat(5) { idx ->
            ConversationHistoryCache.recordIncoming("a1", "t1", "Alice", "Msg $idx", t0 + 10_000L + idx * 100L)
        }
        val capped = ConversationHistoryCache.messagesFor("a1", "t1")
        assertEquals(6, capped.size)
        assertEquals("Msg 4", capped.last().text)

        ConversationHistoryCache.recordIncoming("a1", "t2", "Bob", "Other thread", t0)
        ConversationHistoryCache.clear("a1", "t1")
        assertTrue(ConversationHistoryCache.messagesFor("a1", "t1").isEmpty())
        assertEquals(1, ConversationHistoryCache.messagesFor("a1", "t2").size)
    }

    @Test
    fun `shortcut IDs and contact lookup number normalization remain deterministic`() {
        val s1 = ConversationShortcutManager.accountShortcutId("acct1")
        val s2 = ConversationShortcutManager.conversationShortcutId("acct1", "thread:alpha")
        val s3 = ConversationShortcutManager.conversationShortcutId("acct1", "thread:beta")
        assertNotEquals(s1, s2)
        assertNotEquals(s2, s3)

        assertEquals("+16505550199", ContactLookupHelper.normalizeLookupNumber("+1 (650) 555-0199"))
        assertEquals("6505550199", ContactLookupHelper.normalizeLookupNumber("650-555-0199"))
        assertNull(ContactLookupHelper.normalizeLookupNumber("abc"))
    }
}
