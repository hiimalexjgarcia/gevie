package app.gvoicewv.widget

import app.gvoicewv.notification.NotificationCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentActivityCodecTest {
    private fun item(
        id: String,
        category: NotificationCategory = NotificationCategory.MESSAGES,
        accountId: String = "default",
        accountLabel: String = "Personal",
        title: String = "Alice",
        snippet: String = "Hello",
        ts: Long = 1000L,
        unread: Boolean = true,
    ) = RecentActivityItem(
        id = id,
        accountId = accountId,
        accountLabel = accountLabel,
        category = category,
        title = title,
        snippet = snippet,
        timestampMs = ts,
        unread = unread,
    )

    @Test
    fun `encode and decode round-trips and sanitizes separators and newlines`() {
        val original = listOf(
            item("1", NotificationCategory.MESSAGES, title = "Alice\u001FBob", snippet = "Line1\r\nLine2"),
            item("2", NotificationCategory.VOICEMAIL, unread = false, ts = 2000L),
            item("3", NotificationCategory.CALLS, title = "Carl D", snippet = "Missed call", ts = 3000L),
        )
        val encoded = RecentActivityCodec.encode(original)
        val decoded = RecentActivityCodec.decode(encoded)

        assertEquals(3, decoded.size)
        assertEquals(NotificationCategory.MESSAGES, decoded[0].category)
        assertEquals("Alice Bob", decoded[0].title)
        assertEquals("Line1  Line2", decoded[0].snippet)
        assertFalse(decoded[1].unread)
        assertEquals(NotificationCategory.CALLS, decoded[2].category)
        assertEquals(3000L, decoded[2].timestampMs)
    }

    @Test
    fun `record deduplicates by id and caps stored list at 5 items`() {
        var list = emptyList<RecentActivityItem>()
        repeat(7) { idx ->
            list = RecentActivityCodec.record(list, item("id_$idx", ts = 1000L + idx))
        }
        assertEquals(5, list.size)
        assertEquals("id_6", list.first().id)

        // Recording existing ID updates/moves it without exceeding cap.
        list = RecentActivityCodec.record(list, item("id_4", snippet = "Updated", ts = 9999L))
        assertEquals(5, list.size)
        assertEquals("id_4", list.first().id)
        assertEquals("Updated", list.first().snippet)
    }

    @Test
    fun `read state helpers and snapshot unread counts update accurately`() {
        val items = listOf(
            item("m1", NotificationCategory.MESSAGES, accountId = "a1", unread = true),
            item("m2", NotificationCategory.MESSAGES, accountId = "a2", unread = true),
            item("c1", NotificationCategory.CALLS, accountId = "a1", unread = true),
            item("v1", NotificationCategory.VOICEMAIL, accountId = "a1", unread = true),
        )
        val snap = RecentActivityCodec.snapshot(items)
        assertEquals(2, snap.unreadMessages)
        assertEquals(1, snap.unreadCalls)
        assertEquals(1, snap.unreadVoicemails)
        assertEquals(4, snap.totalUnread)

        val afterMsgA1 = RecentActivityCodec.markCategoryRead(items, NotificationCategory.MESSAGES, accountId = "a1")
        assertFalse(afterMsgA1.first { it.id == "m1" }.unread)
        assertTrue(afterMsgA1.first { it.id == "m2" }.unread)
        assertEquals(3, RecentActivityCodec.snapshot(afterMsgA1).totalUnread)

        val afterItem = RecentActivityCodec.markItemRead(afterMsgA1, "c1")
        assertFalse(afterItem.first { it.id == "c1" }.unread)
        assertEquals(2, RecentActivityCodec.snapshot(afterItem).totalUnread)

        val afterAll = RecentActivityCodec.markAllRead(afterItem)
        assertEquals(0, RecentActivityCodec.snapshot(afterAll).totalUnread)
    }
}
