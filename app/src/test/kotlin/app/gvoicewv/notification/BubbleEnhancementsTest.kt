package app.gvoicewv.notification

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BubbleEnhancementsTest {

    @Before
    fun setUp() {
        BubbleConversationStore.clearAll()
    }

    @After
    fun tearDown() {
        BubbleConversationStore.clearAll()
    }

    @Test
    fun `sanitizeContactName strips bidi chars prefixes trailing colons and collapses whitespace`() {
        assertEquals("(928) 925-0617", BubbleAvatarPolicy.sanitizeContactName("\u202A(928) 925-0617\u202C"))
        assertEquals("Michelle Mathews", BubbleAvatarPolicy.sanitizeContactName("New text message from  Michelle   Mathews:"))
        assertEquals("Alice", BubbleAvatarPolicy.sanitizeContactName("\u200FMessage from Alice\u200E"))
        assertEquals("+1 555-123-4567", BubbleAvatarPolicy.sanitizeContactName("Voicemail from +1 555-123-4567:"))
        assertEquals("Bob", BubbleAvatarPolicy.sanitizeContactName("Call from Bob"))
        assertEquals("Carol", BubbleAvatarPolicy.sanitizeContactName("Missed call from Carol"))
    }

    @Test
    fun `isLookupableContactName rejects generic labels numbers and short strings`() {
        assertTrue(BubbleAvatarPolicy.isLookupableContactName("Michelle Mathews"))
        assertTrue(BubbleAvatarPolicy.isLookupableContactName("Message from Alice"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("\u202A(928) 925-0617\u202C"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("A"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("24463"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("Gevie"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("Google Voice"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("Voicemail"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("Incoming call"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("Missed call"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("Unknown"))
        assertFalse(BubbleAvatarPolicy.isLookupableContactName("Unknown caller"))
    }

    @Test
    fun `extractAvatarInitials and deterministicAvatarColor behave consistently`() {
        assertEquals("MM", BubbleAvatarPolicy.extractAvatarInitials("Michelle Mathews"))
        assertEquals("AJ", BubbleAvatarPolicy.extractAvatarInitials("New text message from Alex middle Jones:"))
        assertEquals("A", BubbleAvatarPolicy.extractAvatarInitials("Alice"))
        assertNull(BubbleAvatarPolicy.extractAvatarInitials("(520) 555-0100"))
        assertNull(BubbleAvatarPolicy.extractAvatarInitials("Google Voice"))

        val colorA = BubbleAvatarPolicy.deterministicAvatarColor("Michelle Mathews")
        val colorB = BubbleAvatarPolicy.deterministicAvatarColor("michelle mathews")
        assertEquals(colorA, colorB)
        assertEquals(
            NotificationHelper.BRAND_COLOR,
            BubbleAvatarPolicy.deterministicAvatarColor("Google Voice"),
        )
        assertEquals(
            NotificationHelper.BRAND_COLOR,
            BubbleAvatarPolicy.deterministicAvatarColor("(520) 555-0100"),
        )
    }

    @Test
    fun `normalizeAvatarUrl allows trusted Google photo hosts and rejects unsafe or generic URLs`() {
        assertEquals(
            "https://lh3.googleusercontent.com/a/ACg8ocI12345=s96-c",
            BubbleAvatarPolicy.normalizeAvatarUrl("https://lh3.googleusercontent.com/a/ACg8ocI12345=s96-c"),
        )
        assertEquals(
            "https://lh3.googleusercontent.com/a/ACg8ocI12345=s96-c",
            BubbleAvatarPolicy.normalizeAvatarUrl("//lh3.googleusercontent.com/a/ACg8ocI12345=s96-c"),
        )
        assertEquals(
            "https://contacts.google.com/photo/abc123",
            BubbleAvatarPolicy.normalizeAvatarUrl("https://contacts.google.com/photo/abc123"),
        )
        assertTrue(BubbleAvatarPolicy.isAllowedAvatarUrl("https://yt3.ggpht.com/avatar/123"))

        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("http://lh3.googleusercontent.com/a/photo"))
        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("https://example.com/avatar.jpg"))
        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("https://www.gstatic.com/images/branding/voice_logo.png"))
        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("https://lh3.googleusercontent.com/default-user"))
        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("https://lh3.googleusercontent.com/a/silhouette.png"))
        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("https://lh3.googleusercontent.com/a/no_photo?x=1"))
        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("https://lh3.googleusercontent.com/a/avatar_anonymous"))
        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("https://lh3.googleusercontent.com/images/branding/foo.png"))
        assertNull(BubbleAvatarPolicy.normalizeAvatarUrl("https://user:pass@lh3.googleusercontent.com/a/ok"))
        assertFalse(BubbleAvatarPolicy.isAllowedAvatarUrl(""))
    }

    @Test
    fun `isValidVoiceConversationUrl requires voice messages path and itemId query param`() {
        assertTrue(
            BubbleAvatarPolicy.isValidVoiceConversationUrl(
                "https://voice.google.com/u/0/messages?itemId=t.%2B15205551234",
            ),
        )
        assertTrue(
            BubbleAvatarPolicy.isValidVoiceConversationUrl(
                "https://voice.google.com/u/0/messages?foo=1&itemId=t.g.abc123",
            ),
        )
        assertFalse(BubbleAvatarPolicy.isValidVoiceConversationUrl("https://voice.google.com/u/0/messages"))
        assertFalse(BubbleAvatarPolicy.isValidVoiceConversationUrl("https://voice.google.com/u/0/calls?itemId=1"))
        assertFalse(BubbleAvatarPolicy.isValidVoiceConversationUrl("https://example.com/u/0/messages?itemId=1"))
        assertFalse(BubbleAvatarPolicy.isValidVoiceConversationUrl(null))
    }

    @Test
    fun `BubbleConversationStore isolates accounts preserves URLs on metadata update and rejects invalid URLs`() {
        val url1 = "https://voice.google.com/u/0/messages?itemId=t.%2B15205551111"
        val url2 = "https://voice.google.com/u/0/messages?itemId=t.%2B15205552222"

        BubbleConversationStore.recordMetadata(
            accountId = "acct1",
            tag = "tag1",
            rawTitle = "Michelle Mathews",
            displayName = "Michelle Mathews",
            phoneNumber = "+15205551111",
            messageSnippet = "Hello",
            senderIcon = null,
            adaptiveIcon = null,
        )
        BubbleConversationStore.recordConversationUrl("acct1", "tag1", "Michelle Mathews", url1)
        BubbleConversationStore.recordConversationUrl("acct1", "tag1", "Michelle Mathews", "https://voice.google.com/u/0/messages")
        BubbleConversationStore.recordConversationUrl("acct2", "tag1", "Michelle Mathews", url2)

        // Updating metadata must preserve the stored conversation URL for acct1/tag1.
        BubbleConversationStore.recordMetadata(
            accountId = "acct1",
            tag = "tag1",
            rawTitle = "Michelle Mathews",
            displayName = "Michelle Mathews",
            phoneNumber = "+15205551111",
            messageSnippet = "Updated snippet",
            senderIcon = null,
            adaptiveIcon = null,
        )

        val acct1Entry = BubbleConversationStore.get("acct1", "tag1")
        assertNotNull(acct1Entry)
        assertEquals("Updated snippet", acct1Entry?.messageSnippet)
        assertEquals(url1, BubbleConversationStore.getUrlForTag("acct1", "tag1"))
        assertEquals(url2, BubbleConversationStore.getUrlForTag("acct2", "tag1"))
        assertNotEquals(url1, url2)

        assertEquals(url1, BubbleConversationStore.getFallbackUrlForSender("acct1", "New text message from michelle mathews:"))
        assertEquals(url2, BubbleConversationStore.getFallbackUrlForSender("acct2", "Michelle Mathews"))
        assertNull(BubbleConversationStore.getFallbackUrlForSender("acct3", "Michelle Mathews"))
    }

    @Test
    fun `BubbleConversationStore suppresses web close while bubble is open or temporarily suppressed`() {
        assertFalse(BubbleConversationStore.shouldSuppressWebClose("acct1", "tag1", nowMs = 1_000L))
        assertFalse(BubbleConversationStore.shouldSuppressWebClose("acct1", null, nowMs = 1_000L))

        // Ref-counted open state is isolated per (accountId, tag).
        BubbleConversationStore.markBubbleOpen("acct1", "tag1")
        BubbleConversationStore.markBubbleOpen("acct1", "tag1")
        assertTrue(BubbleConversationStore.shouldSuppressWebClose("acct1", "tag1", nowMs = 1_000L))
        assertFalse(BubbleConversationStore.shouldSuppressWebClose("acct2", "tag1", nowMs = 1_000L))
        assertFalse(BubbleConversationStore.shouldSuppressWebClose("acct1", "tag2", nowMs = 1_000L))

        BubbleConversationStore.markBubbleClosed("acct1", "tag1")
        assertTrue(BubbleConversationStore.shouldSuppressWebClose("acct1", "tag1", nowMs = 1_000L))
        BubbleConversationStore.markBubbleClosed("acct1", "tag1")
        assertFalse(BubbleConversationStore.shouldSuppressWebClose("acct1", "tag1", nowMs = 1_000L))

        // Temporary suppression lasts until nowMs >= expiry and keeps the longer deadline.
        BubbleConversationStore.suppressWebCloseTemporarily("acct1", "tag1", durationMs = 5_000L, nowMs = 10_000L)
        BubbleConversationStore.suppressWebCloseTemporarily("acct1", "tag1", durationMs = 1_000L, nowMs = 11_000L)
        assertTrue(BubbleConversationStore.shouldSuppressWebClose("acct1", "tag1", nowMs = 14_999L))
        assertFalse(BubbleConversationStore.shouldSuppressWebClose("acct1", "tag1", nowMs = 15_000L))
        assertFalse(BubbleConversationStore.shouldSuppressWebClose("acct1", "tag1", nowMs = 15_001L))
    }

    @Test
    fun `BubbleConversationStore maps multiple web tags to one conversation tag and cancels only after last closes`() {
        val convTag = "conv:name:alex garcia"
        BubbleConversationStore.registerWebTag("acct1", "gv:msg1", convTag)
        BubbleConversationStore.registerWebTag("acct1", "gv:msg2", convTag)
        BubbleConversationStore.registerWebTag("acct2", "gv:msg1", convTag)

        // Closing msg1 on acct1 while msg2 is still active must NOT cancel convTag.
        assertNull(BubbleConversationStore.onWebTagClosed("acct1", "gv:msg1"))
        // Closing msg2 (last active web tag on acct1) cancels convTag.
        assertEquals(convTag, BubbleConversationStore.onWebTagClosed("acct1", "gv:msg2"))
        // acct2 is isolated and still has its own active msg1.
        assertEquals(convTag, BubbleConversationStore.onWebTagClosed("acct2", "gv:msg1"))

        // Unmapped tags (e.g. calls, voicemail) pass through unchanged.
        assertEquals("gv:call_99", BubbleConversationStore.onWebTagClosed("acct1", "gv:call_99"))

        // clearActiveWebTags removes tracked web tags so later close passes through as unmapped.
        BubbleConversationStore.registerWebTag("acct1", "gv:msg3", convTag)
        BubbleConversationStore.registerWebTag("acct1", "gv:msg4", convTag)
        BubbleConversationStore.clearActiveWebTags("acct1", convTag)
        assertEquals("gv:msg3", BubbleConversationStore.onWebTagClosed("acct1", "gv:msg3"))
    }
}
