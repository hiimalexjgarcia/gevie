package app.gvoicewv.call

import app.gvoicewv.data.CallRedirectionMode
import java.util.Locale

enum class CallRedirectionDecision {
    PLACE_UNMODIFIED,
    REDIRECT_TO_GVOICE,
    ASK_USER,
}

/**
 * Pure-Kotlin decision policy for [GVoiceCallRedirectionService] determining whether an outbound
 * dialer call should pass through to the carrier, redirect to Gevie, or ask the user.
 */
internal object CallRedirectionPolicy {

    private val COUNTRY_CALLING_CODES = mapOf(
        "us" to "1",
        "ca" to "1",
        "pr" to "1",
        "vi" to "1",
        "gu" to "1",
        "gb" to "44",
        "uk" to "44",
        "au" to "61",
        "nz" to "64",
        "de" to "49",
        "fr" to "33",
        "es" to "34",
        "it" to "39",
        "nl" to "31",
        "be" to "32",
        "ch" to "41",
        "at" to "43",
        "se" to "46",
        "no" to "47",
        "dk" to "45",
        "fi" to "358",
        "ie" to "353",
        "pt" to "351",
        "pl" to "48",
        "jp" to "81",
        "kr" to "82",
        "cn" to "86",
        "tw" to "886",
        "hk" to "852",
        "sg" to "65",
        "in" to "91",
        "mx" to "52",
        "br" to "55",
        "ar" to "54",
        "co" to "57",
        "za" to "27",
    )

    fun decide(
        mode: CallRedirectionMode,
        rawNumber: String,
        isEmergencyNumber: Boolean,
        networkCountryIso: String?,
        allowInteractiveResponse: Boolean,
        bypassed: Boolean,
    ): CallRedirectionDecision {
        if (mode == CallRedirectionMode.OFF || bypassed || isEmergencyNumber) {
            return CallRedirectionDecision.PLACE_UNMODIFIED
        }

        val normalized = normalizeNumber(rawNumber)
        if (normalized.isEmpty() || isShortOrServiceCode(normalized)) {
            return CallRedirectionDecision.PLACE_UNMODIFIED
        }

        return when (mode) {
            CallRedirectionMode.OFF -> CallRedirectionDecision.PLACE_UNMODIFIED
            CallRedirectionMode.ALL_CALLS -> CallRedirectionDecision.REDIRECT_TO_GVOICE
            CallRedirectionMode.INTERNATIONAL_ONLY -> {
                if (isInternationalNumber(normalized, networkCountryIso)) {
                    CallRedirectionDecision.REDIRECT_TO_GVOICE
                } else {
                    CallRedirectionDecision.PLACE_UNMODIFIED
                }
            }
            CallRedirectionMode.ASK_EVERY_TIME -> {
                if (allowInteractiveResponse) {
                    CallRedirectionDecision.ASK_USER
                } else {
                    CallRedirectionDecision.PLACE_UNMODIFIED
                }
            }
        }
    }

    fun normalizeNumber(raw: String): String {
        val withoutScheme = if (raw.startsWith("tel:", ignoreCase = true)) {
            raw.substring(4)
        } else {
            raw
        }
        return buildString {
            for (ch in withoutScheme.trim()) {
                when {
                    ch.isDigit() -> append(ch)
                    ch == '+' && isEmpty() -> append(ch)
                    ch == '*' || ch == '#' -> append(ch)
                }
            }
        }
    }

    fun isShortOrServiceCode(normalized: String): Boolean {
        if (normalized.contains('*') || normalized.contains('#')) return true
        val digits = normalized.count { it.isDigit() }
        return digits < 4
    }

    fun isInternationalNumber(
        normalizedNumber: String,
        networkCountryIso: String?,
    ): Boolean {
        val iso = networkCountryIso?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val homeCallingCode = COUNTRY_CALLING_CODES[iso] ?: "1"

        if (normalizedNumber.startsWith("+")) {
            val withoutPlus = normalizedNumber.substring(1)
            return !withoutPlus.startsWith(homeCallingCode)
        }

        if (homeCallingCode == "1") {
            return normalizedNumber.startsWith("011") || normalizedNumber.startsWith("00")
        }

        return normalizedNumber.startsWith("00")
    }
}
