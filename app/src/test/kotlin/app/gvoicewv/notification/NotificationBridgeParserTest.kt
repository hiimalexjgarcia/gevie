package app.gvoicewv.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationBridgeParserTest {

    @Test
    fun `parse show sms notification decodes escapes and classifies MESSAGES`() {
        val raw = """{"type":"show","notifKey":"gv-n-1","title":"Alice \"Work\"","body":"Line 1\nLine 2 \u2022 ok","tag":"gv:msg_123","requireInteraction":false}"""
        val action = NotificationBridgeParser.parse(raw) as BridgeIncomingAction.ShowNotification

        assertEquals("gv-n-1", action.notifKey)
        assertEquals("Alice \"Work\"", action.title)
        assertEquals("Line 1\nLine 2 \u2022 ok", action.body)
        assertEquals("gv:msg_123", action.tag)
        assertEquals(false, action.requireInteraction)
        assertEquals(NotificationCategory.MESSAGES, action.category)
    }

    @Test
    fun `parse show voicemail notification classifies VOICEMAIL`() {
        val raw = """{"type":"show","notifKey":"gv-n-2","title":"Voicemail from +15551234567:","body":"Hey call me back","tag":"","requireInteraction":false}"""
        val action = NotificationBridgeParser.parse(raw) as BridgeIncomingAction.ShowNotification

        assertEquals("gv:gv-n-2", action.tag)
        assertEquals(NotificationCategory.VOICEMAIL, action.category)
    }

    @Test
    fun `parse show call notifications classify CALLS`() {
        val incomingRaw = """{"type":"show","notifKey":"gv-n-3","title":"Call from Bob","body":"+15559876543","tag":"gv:call_1","requireInteraction":true}"""
        val incoming = NotificationBridgeParser.parse(incomingRaw) as BridgeIncomingAction.ShowNotification
        assertEquals(NotificationCategory.CALLS, incoming.category)
        assertEquals(true, incoming.requireInteraction)

        val missedRaw = """{"type":"show","notifKey":"gv-n-4","title":"Bob","body":"Missed call","tag":"gv:call_2","requireInteraction":false}"""
        val missed = NotificationBridgeParser.parse(missedRaw) as BridgeIncomingAction.ShowNotification
        assertEquals(NotificationCategory.CALLS, missed.category)
    }

    @Test
    fun `parse close and request_permission actions`() {
        val closeAction = NotificationBridgeParser.parse(
            """{"type":"close","notifKey":"gv-n-5"}""",
        ) as BridgeIncomingAction.CloseNotification
        assertEquals("gv-n-5", closeAction.notifKey)
        assertEquals("gv:gv-n-5", closeAction.tag)

        val permAction = NotificationBridgeParser.parse(
            """{"type":"request_permission","requestId":"perm-7"}""",
        ) as BridgeIncomingAction.RequestPermission
        assertEquals("perm-7", permAction.requestId)
    }

    @Test
    fun `fallbackUrlFor maps categories to matching voice routes`() {
        assertEquals("https://voice.google.com/u/0/messages", NotificationBridgeParser.fallbackUrlFor(NotificationCategory.MESSAGES.name))
        assertEquals("https://voice.google.com/u/0/voicemail", NotificationBridgeParser.fallbackUrlFor(NotificationCategory.VOICEMAIL.name))
        assertEquals("https://voice.google.com/u/0/calls", NotificationBridgeParser.fallbackUrlFor(NotificationCategory.CALLS.name))
        assertEquals("https://voice.google.com/u/0/messages", NotificationBridgeParser.fallbackUrlFor(null))
    }

    @Test
    fun `parse show validates allowed iconUrl and drops disallowed ones`() {
        val allowedRaw = """{"type":"show","notifKey":"gv-n-10","title":"Alice","body":"Hi","tag":"gv:msg_10","iconUrl":"//lh3.googleusercontent.com/a/realphoto=s96-c"}"""
        val allowed = NotificationBridgeParser.parse(allowedRaw) as BridgeIncomingAction.ShowNotification
        assertEquals("https://lh3.googleusercontent.com/a/realphoto=s96-c", allowed.iconUrl)

        val disallowedRaw = """{"type":"show","notifKey":"gv-n-11","title":"Alice","body":"Hi","tag":"gv:msg_11","iconUrl":"https://lh3.googleusercontent.com/default-user"}"""
        val disallowed = NotificationBridgeParser.parse(disallowedRaw) as BridgeIncomingAction.ShowNotification
        assertNull(disallowed.iconUrl)
    }

    @Test
    fun `parse resolved_url handles valid blank and missing requestId`() {
        val valid = NotificationBridgeParser.parse(
            """{"type":"resolved_url","requestId":"resolve-1","url":"https://voice.google.com/u/0/messages?itemId=t.%2B15551234567"}""",
        ) as BridgeIncomingAction.ResolvedNotificationUrl
        assertEquals("resolve-1", valid.requestId)
        assertEquals("https://voice.google.com/u/0/messages?itemId=t.%2B15551234567", valid.url)

        val blankUrl = NotificationBridgeParser.parse(
            """{"type":"resolved_url","requestId":"resolve-2","url":"   "}""",
        ) as BridgeIncomingAction.ResolvedNotificationUrl
        assertEquals("resolve-2", blankUrl.requestId)
        assertNull(blankUrl.url)

        assertNull(NotificationBridgeParser.parse("""{"type":"resolved_url","url":"https://voice.google.com/u/0/messages?itemId=1"}"""))
    }

    @Test
    fun `rejects invalid empty or oversized payloads`() {
        assertNull(NotificationBridgeParser.parse(""))
        assertNull(NotificationBridgeParser.parse("not json"))
        assertNull(NotificationBridgeParser.parse("""{"type":"show","title":"No Key"}"""))
        assertNull(NotificationBridgeParser.parse("""{"type":"unknown","notifKey":"x"}"""))
        assertNull(NotificationBridgeParser.parse("""{"type":"show","notifKey":"1"} trailing"""))
        assertNull(NotificationBridgeParser.parse("x".repeat(20_000)))
    }
}
