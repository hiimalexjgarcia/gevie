package app.gvoicewv.notification

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationTagsTest {

    @Test
    fun `null or blank account leaves the tag untouched`() {
        assertEquals("gv:abc", NotificationTags.resolve(null, "gv:abc"))
        assertEquals("gv:abc", NotificationTags.resolve("", "gv:abc"))
        assertEquals("gv:abc", NotificationTags.resolve("   ", "gv:abc"))
    }

    @Test
    fun `account id namespaces the tag`() {
        assertEquals("acct:a1:gv:abc", NotificationTags.resolve("a1", "gv:abc"))
    }

    @Test
    fun `different accounts produce different tags for the same base tag`() {
        val a = NotificationTags.resolve("a1", "gv:dup")
        val b = NotificationTags.resolve("a2", "gv:dup")
        assertEquals(false, a == b)
    }

    @Test
    fun `messageConversationTag coalesces repeated messages from same contact name`() {
        val first = NotificationTags.messageConversationTag(
            rawTitle = "Alex Garcia",
            resolvedTitle = "Alex Garcia",
            phoneNumber = null,
            fallbackTag = "gv:ac6caa00",
        )
        val second = NotificationTags.messageConversationTag(
            rawTitle = "Alex Garcia",
            resolvedTitle = "Alex Garcia",
            phoneNumber = null,
            fallbackTag = "gv:5cf45939",
        )
        assertEquals("conv:name:alex garcia", first)
        assertEquals(first, second)
    }

    @Test
    fun `messageConversationTag normalizes phone number formats to canonical US digits`() {
        val t1 = NotificationTags.messageConversationTag(
            rawTitle = "+1 (520) 329-1498",
            resolvedTitle = "+1 (520) 329-1498",
            phoneNumber = null,
            fallbackTag = "gv:1",
        )
        val t2 = NotificationTags.messageConversationTag(
            rawTitle = "\u202A(520) 329-1498\u202C",
            resolvedTitle = "\u202A(520) 329-1498\u202C",
            phoneNumber = null,
            fallbackTag = "gv:2",
        )
        val t3 = NotificationTags.messageConversationTag(
            rawTitle = "Alex",
            resolvedTitle = "Alex",
            phoneNumber = "5203291498",
            fallbackTag = "gv:3",
        )
        assertEquals("conv:tel:5203291498", t1)
        assertEquals("conv:tel:5203291498", t2)
        assertEquals("conv:tel:5203291498", t3)
    }

    @Test
    fun `messageConversationTag handles short codes group MMS and falls back for generic titles`() {
        assertEquals(
            "conv:name:24463",
            NotificationTags.messageConversationTag(
                rawTitle = "\u202A24463\u202C",
                resolvedTitle = "\u202A24463\u202C",
                phoneNumber = null,
                fallbackTag = "gv:short1",
            ),
        )
        assertEquals(
            "conv:name:alice, bob",
            NotificationTags.messageConversationTag(
                rawTitle = "Alice, Bob",
                resolvedTitle = "Alice, Bob",
                phoneNumber = null,
                fallbackTag = "gv:group1",
            ),
        )
        assertEquals(
            "gv:generic1",
            NotificationTags.messageConversationTag(
                rawTitle = "Gevie",
                resolvedTitle = "Gevie",
                phoneNumber = null,
                fallbackTag = "gv:generic1",
            ),
        )
        assertEquals(
            "gv:generic2",
            NotificationTags.messageConversationTag(
                rawTitle = "Google Voice",
                resolvedTitle = "Google Voice",
                phoneNumber = null,
                fallbackTag = "gv:generic2",
            ),
        )
        assertEquals(
            "gv:empty",
            NotificationTags.messageConversationTag(
                rawTitle = "",
                resolvedTitle = "",
                phoneNumber = null,
                fallbackTag = "gv:empty",
            ),
        )
    }
}