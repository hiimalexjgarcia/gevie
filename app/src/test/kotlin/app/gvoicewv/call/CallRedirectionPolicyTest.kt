package app.gvoicewv.call

import app.gvoicewv.data.CallRedirectionMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CallRedirectionPolicyTest {
    @Before
    fun setUp() {
        CallRedirectionBypass.clear()
    }

    @After
    fun tearDown() {
        CallRedirectionBypass.clear()
    }

    @Test
    fun `off mode always places calls unmodified`() {
        assertEquals(
            CallRedirectionDecision.PLACE_UNMODIFIED,
            CallRedirectionPolicy.decide(
                mode = CallRedirectionMode.OFF,
                rawNumber = "+16505550100",
                isEmergencyNumber = false,
                networkCountryIso = "us",
                allowInteractiveResponse = true,
                bypassed = false,
            ),
        )
    }

    @Test
    fun `emergency numbers and bypass entries never redirect`() {
        for (mode in listOf(
            CallRedirectionMode.ALL_CALLS,
            CallRedirectionMode.INTERNATIONAL_ONLY,
            CallRedirectionMode.ASK_EVERY_TIME,
        )) {
            assertEquals(
                CallRedirectionDecision.PLACE_UNMODIFIED,
                CallRedirectionPolicy.decide(
                    mode = mode,
                    rawNumber = "911",
                    isEmergencyNumber = true,
                    networkCountryIso = "us",
                    allowInteractiveResponse = true,
                    bypassed = false,
                ),
            )
            assertEquals(
                CallRedirectionDecision.PLACE_UNMODIFIED,
                CallRedirectionPolicy.decide(
                    mode = mode,
                    rawNumber = "+442079460958",
                    isEmergencyNumber = false,
                    networkCountryIso = "us",
                    allowInteractiveResponse = true,
                    bypassed = true,
                ),
            )
        }
    }

    @Test
    fun `short and service codes stay on cellular network`() {
        assertTrue(CallRedirectionPolicy.isShortOrServiceCode("*67"))
        assertTrue(CallRedirectionPolicy.isShortOrServiceCode("#31#"))
        assertTrue(CallRedirectionPolicy.isShortOrServiceCode("*123#"))
        assertTrue(CallRedirectionPolicy.isShortOrServiceCode("611"))
        assertFalse(CallRedirectionPolicy.isShortOrServiceCode("+16505550100"))

        assertEquals(
            CallRedirectionDecision.PLACE_UNMODIFIED,
            CallRedirectionPolicy.decide(
                mode = CallRedirectionMode.ALL_CALLS,
                rawNumber = "*67",
                isEmergencyNumber = false,
                networkCountryIso = "us",
                allowInteractiveResponse = true,
                bypassed = false,
            ),
        )
    }

    @Test
    fun `all calls and ask every time modes follow interactive constraint`() {
        assertEquals(
            CallRedirectionDecision.REDIRECT_TO_GVOICE,
            CallRedirectionPolicy.decide(
                mode = CallRedirectionMode.ALL_CALLS,
                rawNumber = "(650) 555-0100",
                isEmergencyNumber = false,
                networkCountryIso = "us",
                allowInteractiveResponse = false,
                bypassed = false,
            ),
        )
        assertEquals(
            CallRedirectionDecision.ASK_USER,
            CallRedirectionPolicy.decide(
                mode = CallRedirectionMode.ASK_EVERY_TIME,
                rawNumber = "(650) 555-0100",
                isEmergencyNumber = false,
                networkCountryIso = "us",
                allowInteractiveResponse = true,
                bypassed = false,
            ),
        )
        assertEquals(
            CallRedirectionDecision.PLACE_UNMODIFIED,
            CallRedirectionPolicy.decide(
                mode = CallRedirectionMode.ASK_EVERY_TIME,
                rawNumber = "(650) 555-0100",
                isEmergencyNumber = false,
                networkCountryIso = "us",
                allowInteractiveResponse = false,
                bypassed = false,
            ),
        )
    }

    @Test
    fun `international detection handles US GB and null network ISOs`() {
        assertFalse(CallRedirectionPolicy.isInternationalNumber("+16505550100", "us"))
        assertFalse(CallRedirectionPolicy.isInternationalNumber("6505550100", "us"))
        assertTrue(CallRedirectionPolicy.isInternationalNumber("+442079460958", "us"))
        assertTrue(CallRedirectionPolicy.isInternationalNumber("011442079460958", "us"))

        assertFalse(CallRedirectionPolicy.isInternationalNumber("+442079460958", "gb"))
        assertTrue(CallRedirectionPolicy.isInternationalNumber("+16505550100", "gb"))
        assertTrue(CallRedirectionPolicy.isInternationalNumber("0016505550100", "gb"))

        assertEquals(
            CallRedirectionDecision.PLACE_UNMODIFIED,
            CallRedirectionPolicy.decide(
                mode = CallRedirectionMode.INTERNATIONAL_ONLY,
                rawNumber = "(650) 555-0100",
                isEmergencyNumber = false,
                networkCountryIso = "us",
                allowInteractiveResponse = true,
                bypassed = false,
            ),
        )
        assertEquals(
            CallRedirectionDecision.REDIRECT_TO_GVOICE,
            CallRedirectionPolicy.decide(
                mode = CallRedirectionMode.INTERNATIONAL_ONLY,
                rawNumber = "+44 20 7946 0958",
                isEmergencyNumber = false,
                networkCountryIso = "us",
                allowInteractiveResponse = true,
                bypassed = false,
            ),
        )

        // Null ISO falls back cleanly without false-redirecting local numbers.
        assertFalse(CallRedirectionPolicy.isInternationalNumber("6505550100", null))
        assertTrue(CallRedirectionPolicy.isInternationalNumber("011442079460958", null))
    }

    @Test
    fun `bypass entries are one-shot and respect number normalization and TTL`() {
        CallRedirectionBypass.recordBypass("(650) 555-0100", nowMs = 1_000L, ttlMs = 5_000L)

        assertFalse(CallRedirectionBypass.consumeIfMatches("+16505550199", nowMs = 2_000L))
        assertTrue(CallRedirectionBypass.consumeIfMatches("650-555-0100", nowMs = 2_000L))
        // Second check is already consumed.
        assertFalse(CallRedirectionBypass.consumeIfMatches("650-555-0100", nowMs = 2_100L))

        CallRedirectionBypass.recordBypass("+16505550100", nowMs = 10_000L, ttlMs = 5_000L)
        assertFalse(CallRedirectionBypass.consumeIfMatches("+16505550100", nowMs = 15_001L))
    }
}
