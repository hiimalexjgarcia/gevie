package app.gvoicewv.intent

import android.content.Intent
import app.gvoicewv.web.OriginPolicy
import app.gvoicewv.web.isWebPageActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentRouterTest {

    @Test
    fun `dial tel intent normalizes number and builds call url`() {
        val route = IntentRouter.route(
            action = IntentRouter.ACTION_DIAL,
            dataUri = "tel:+1 (555) 123-4567",
            sharedText = null,
        )
        assertEquals(
            InboundRoute.Dial(
                phoneNumber = "+15551234567",
                targetUrl = "https://voice.google.com/u/0/calls?a=nc,%2B15551234567",
            ),
            route,
        )
    }

    @Test
    fun `empty tel uri falls back to default home route`() {
        val route = IntentRouter.route(
            action = IntentRouter.ACTION_DIAL,
            dataUri = "tel:   ",
            sharedText = null,
        )
        assertEquals(InboundRoute.Default, route)
    }

    @Test
    fun `smsto intent extracts recipient and body`() {
        val route = IntentRouter.route(
            action = IntentRouter.ACTION_SENDTO,
            dataUri = "smsto:+15551234567?body=Hello%20World",
            sharedText = null,
        )
        assertEquals(
            InboundRoute.ComposeMessage(
                recipient = "+15551234567",
                body = "Hello World",
                targetUrl = "https://voice.google.com/u/0/messages",
                clipboardPrefill = "Hello World",
            ),
            route,
        )
    }

    @Test
    fun `sms intent without body uses recipient for clipboard prefill`() {
        val route = IntentRouter.route(
            action = IntentRouter.ACTION_VIEW,
            dataUri = "sms:5551234567",
            sharedText = null,
        )
        assertEquals(
            InboundRoute.ComposeMessage(
                recipient = "5551234567",
                body = null,
                targetUrl = "https://voice.google.com/u/0/messages",
                clipboardPrefill = "5551234567",
            ),
            route,
        )
    }

    @Test
    fun `share text intent opens messages with shared text prefill`() {
        val route = IntentRouter.route(
            action = IntentRouter.ACTION_SEND,
            dataUri = null,
            sharedText = "Check out this link: https://example.com",
        )
        val compose = route as InboundRoute.ComposeMessage
        assertNull(compose.recipient)
        assertEquals("Check out this link: https://example.com", compose.body)
        assertEquals("https://voice.google.com/u/0/messages", compose.targetUrl)
        assertEquals("Check out this link: https://example.com", compose.clipboardPrefill)
    }

    @Test
    fun `main launcher intent returns default route`() {
        val route = IntentRouter.route(
            action = "android.intent.action.MAIN",
            dataUri = null,
            sharedText = null,
        )
        assertEquals(InboundRoute.Default, route)
        assertEquals(OriginPolicy.VOICE_HOME_URL, InboundRoute.Default.TARGET_URL)
    }

    @Test
    fun `launcher shortcut actions route directly to app sections`() {
        assertEquals(
            InboundRoute.OpenSection("https://voice.google.com/u/0/calls"),
            IntentRouter.route(IntentRouter.ACTION_SHORTCUT_CALLS, null, null),
        )
        assertEquals(
            InboundRoute.OpenSection("https://voice.google.com/u/0/messages"),
            IntentRouter.route(IntentRouter.ACTION_SHORTCUT_MESSAGES, null, null),
        )
        assertEquals(
            InboundRoute.OpenSection("https://voice.google.com/u/0/voicemail"),
            IntentRouter.route(IntentRouter.ACTION_SHORTCUT_VOICEMAIL, null, null),
        )
    }

    @Test
    fun `ACTION_CALL routes through dialer pipeline`() {
        assertEquals(
            InboundRoute.Dial(
                phoneNumber = "+16505550100",
                targetUrl = "https://voice.google.com/u/0/calls?a=nc,%2B16505550100",
            ),
            IntentRouter.route(Intent.ACTION_CALL, "tel:+16505550100", null),
        )
    }

    @Test
    fun `VIEW voice web links open in app and third-party URLs fall back to default`() {
        assertEquals(
            InboundRoute.OpenSection("https://voice.google.com/u/0/messages"),
            IntentRouter.route(Intent.ACTION_VIEW, "https://voice.google.com/u/0/messages", null),
        )
        assertEquals(
            InboundRoute.Default,
            IntentRouter.route(Intent.ACTION_VIEW, "https://example.com/messages", null),
        )
    }

    @Test
    fun `SEND and SEND_MULTIPLE with shared media route to ComposeMessage with hasSharedMedia`() {
        assertEquals(
            InboundRoute.ComposeMessage(
                recipient = null,
                body = "Check photo",
                targetUrl = "https://voice.google.com/u/0/messages",
                clipboardPrefill = "Check photo",
                hasSharedMedia = true,
            ),
            IntentRouter.route(Intent.ACTION_SEND, null, "Check photo", sharedMediaCount = 1),
        )
        assertEquals(
            InboundRoute.ComposeMessage(
                recipient = null,
                body = null,
                targetUrl = "https://voice.google.com/u/0/messages",
                clipboardPrefill = null,
                hasSharedMedia = true,
            ),
            IntentRouter.route(Intent.ACTION_SEND_MULTIPLE, null, null, sharedMediaCount = 2),
        )
    }

    @Test
    fun `new call and new message shortcuts route to calls and messages`() {
        assertEquals(
            InboundRoute.OpenSection("https://voice.google.com/u/0/calls"),
            IntentRouter.route(IntentRouter.ACTION_SHORTCUT_NEW_CALL, null, null),
        )
        assertEquals(
            InboundRoute.OpenSection("https://voice.google.com/u/0/messages"),
            IntentRouter.route(IntentRouter.ACTION_SHORTCUT_NEW_MESSAGE, null, null),
        )
    }

    @Test
    fun `shouldLoadDefaultRoute skips reload when page is already active`() {
        assertFalse(IntentRouter.shouldLoadDefaultRoute(hasActivePage = true))
        assertTrue(IntentRouter.shouldLoadDefaultRoute(hasActivePage = false))
    }

    @Test
    fun `shouldConsumeInboundIntent rejects already handled or history intents`() {
        assertTrue(IntentRouter.shouldConsumeInboundIntent(alreadyHandled = false, launchedFromHistory = false))
        assertFalse(IntentRouter.shouldConsumeInboundIntent(alreadyHandled = true, launchedFromHistory = false))
        assertFalse(IntentRouter.shouldConsumeInboundIntent(alreadyHandled = false, launchedFromHistory = true))
        assertFalse(IntentRouter.shouldConsumeInboundIntent(alreadyHandled = true, launchedFromHistory = true))
    }

    @Test
    fun `shouldDispatchLaunchIntent handles explicit targets default cold starts and replays`() {
        // Fresh explicit action or explicit account target dispatches even when a page is active.
        assertTrue(
            IntentRouter.shouldDispatchLaunchIntent(
                alreadyHandled = false,
                launchedFromHistory = false,
                hasExplicitAction = true,
                hasExplicitAccount = false,
                hasActivePage = true,
            ),
        )
        assertTrue(
            IntentRouter.shouldDispatchLaunchIntent(
                alreadyHandled = false,
                launchedFromHistory = false,
                hasExplicitAction = false,
                hasExplicitAccount = true,
                hasActivePage = true,
            ),
        )

        // Fresh default launch avoids redundant load when active, loads when blank.
        assertFalse(
            IntentRouter.shouldDispatchLaunchIntent(
                alreadyHandled = false,
                launchedFromHistory = false,
                hasExplicitAction = false,
                hasExplicitAccount = false,
                hasActivePage = true,
            ),
        )
        assertTrue(
            IntentRouter.shouldDispatchLaunchIntent(
                alreadyHandled = false,
                launchedFromHistory = false,
                hasExplicitAction = false,
                hasExplicitAccount = false,
                hasActivePage = false,
            ),
        )

        // Already-handled or history-launched intents never replay even with explicit extras.
        assertFalse(
            IntentRouter.shouldDispatchLaunchIntent(
                alreadyHandled = true,
                launchedFromHistory = false,
                hasExplicitAction = true,
                hasExplicitAccount = true,
                hasActivePage = false,
            ),
        )
        assertFalse(
            IntentRouter.shouldDispatchLaunchIntent(
                alreadyHandled = false,
                launchedFromHistory = true,
                hasExplicitAction = true,
                hasExplicitAccount = true,
                hasActivePage = false,
            ),
        )
    }

    @Test
    fun `isWebPageActive reflects destroyed in-flight and committed page states`() {
        assertFalse(isWebPageActive(isDestroyed = true, hasRequestedLoad = true, currentUrl = "https://voice.google.com/u/0/messages"))
        assertFalse(isWebPageActive(isDestroyed = false, hasRequestedLoad = false, currentUrl = null))
        assertFalse(isWebPageActive(isDestroyed = false, hasRequestedLoad = false, currentUrl = "   "))
        assertFalse(isWebPageActive(isDestroyed = false, hasRequestedLoad = false, currentUrl = "about:blank"))
        assertFalse(isWebPageActive(isDestroyed = false, hasRequestedLoad = false, currentUrl = "ABOUT:BLANK"))
        assertTrue(isWebPageActive(isDestroyed = false, hasRequestedLoad = true, currentUrl = null))
        assertTrue(isWebPageActive(isDestroyed = false, hasRequestedLoad = false, currentUrl = "https://voice.google.com/u/0/messages"))
    }
}
