package app.gvoicewv.intent

import app.gvoicewv.web.OriginPolicy
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

sealed interface InboundRoute {
    data class Dial(val phoneNumber: String, val targetUrl: String) : InboundRoute

    data class OpenSection(val targetUrl: String) : InboundRoute

    data class ComposeMessage(
        val recipient: String?,
        val body: String?,
        val targetUrl: String,
        val clipboardPrefill: String?,
        val hasSharedMedia: Boolean = false,
    ) : InboundRoute

    data object Default : InboundRoute {
        const val TARGET_URL: String = OriginPolicy.VOICE_HOME_URL
    }
}

/**
 * Pure-Kotlin router translating inbound Android DIAL, CALL, VIEW,
 * SENDTO (sms/smsto), SEND / SEND_MULTIPLE, and launcher/widget shortcut intents into Gevie
 * web destinations.
 */
object IntentRouter {
    const val ACTION_DIAL = "android.intent.action.DIAL"
    const val ACTION_CALL = "android.intent.action.CALL"
    const val ACTION_VIEW = "android.intent.action.VIEW"
    const val ACTION_SENDTO = "android.intent.action.SENDTO"
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"
    const val ACTION_SHORTCUT_CALLS = "app.gvoicewv.action.SHORTCUT_CALLS"
    const val ACTION_SHORTCUT_MESSAGES = "app.gvoicewv.action.SHORTCUT_MESSAGES"
    const val ACTION_SHORTCUT_VOICEMAIL = "app.gvoicewv.action.SHORTCUT_VOICEMAIL"
    const val ACTION_SHORTCUT_NEW_CALL = "app.gvoicewv.action.SHORTCUT_NEW_CALL"
    const val ACTION_SHORTCUT_NEW_MESSAGE = "app.gvoicewv.action.SHORTCUT_NEW_MESSAGE"
    const val EXTRA_ACCOUNT_ID = "gvoice_account_id"

    private const val VOICE_CALLS_BASE = "https://voice.google.com/u/0/calls?a=nc,"
    private const val VOICE_CALLS_URL = "https://voice.google.com/u/0/calls"
    private const val VOICE_MESSAGES_URL = "https://voice.google.com/u/0/messages"
    private const val VOICE_VOICEMAIL_URL = "https://voice.google.com/u/0/voicemail"

    fun route(
        action: String?,
        dataUri: String?,
        sharedText: String?,
        sharedMediaCount: Int = 0,
    ): InboundRoute {
        when (action) {
            ACTION_SHORTCUT_CALLS,
            ACTION_SHORTCUT_NEW_CALL -> return InboundRoute.OpenSection(VOICE_CALLS_URL)
            ACTION_SHORTCUT_MESSAGES,
            ACTION_SHORTCUT_NEW_MESSAGE -> return InboundRoute.OpenSection(VOICE_MESSAGES_URL)
            ACTION_SHORTCUT_VOICEMAIL -> return InboundRoute.OpenSection(VOICE_VOICEMAIL_URL)
        }

        val trimmedUri = dataUri?.trim().orEmpty()
        val lowerUri = trimmedUri.lowercase(Locale.ROOT)

        if (lowerUri.startsWith("tel:")) {
            val number = normalizePhoneNumber(percentDecode(trimmedUri.substring(4)))
            if (number.isNotEmpty()) {
                val encoded = URLEncoder.encode(number, StandardCharsets.UTF_8.name())
                return InboundRoute.Dial(
                    phoneNumber = number,
                    targetUrl = "$VOICE_CALLS_BASE$encoded",
                )
            }
            return InboundRoute.Default
        }

        if (lowerUri.startsWith("sms:") || lowerUri.startsWith("smsto:")) {
            return parseSmsUri(trimmedUri, sharedText)
        }

        if (action == ACTION_VIEW &&
            OriginPolicy.classify(trimmedUri) == OriginPolicy.Destination.VOICE_APP
        ) {
            return InboundRoute.OpenSection(trimmedUri)
        }

        val cleanedText = sharedText?.trim()?.takeIf { it.isNotEmpty() }
        if ((action == ACTION_SEND || action == ACTION_SEND_MULTIPLE) &&
            (cleanedText != null || sharedMediaCount > 0)
        ) {
            return InboundRoute.ComposeMessage(
                recipient = null,
                body = cleanedText,
                targetUrl = VOICE_MESSAGES_URL,
                clipboardPrefill = cleanedText,
                hasSharedMedia = sharedMediaCount > 0,
            )
        }

        return InboundRoute.Default
    }

    fun shouldConsumeInboundIntent(
        alreadyHandled: Boolean,
        launchedFromHistory: Boolean,
    ): Boolean = !alreadyHandled && !launchedFromHistory

    fun shouldLoadDefaultRoute(hasActivePage: Boolean): Boolean = !hasActivePage

    fun shouldDispatchLaunchIntent(
        alreadyHandled: Boolean,
        launchedFromHistory: Boolean,
        hasExplicitAction: Boolean,
        hasExplicitAccount: Boolean,
        hasActivePage: Boolean,
    ): Boolean {
        if (!shouldConsumeInboundIntent(alreadyHandled, launchedFromHistory)) {
            return false
        }
        return hasExplicitAction || hasExplicitAccount || shouldLoadDefaultRoute(hasActivePage)
    }

    private fun parseSmsUri(uri: String, fallbackBody: String?): InboundRoute.ComposeMessage {
        val colonIdx = uri.indexOf(':')
        var remainder = uri.substring(colonIdx + 1)
        if (remainder.startsWith("//")) {
            remainder = remainder.substring(2)
        }

        val queryIdx = remainder.indexOf('?')
        val rawRecipient = if (queryIdx >= 0) remainder.substring(0, queryIdx) else remainder
        val rawQuery = if (queryIdx >= 0) remainder.substring(queryIdx + 1) else ""

        val decodedRecipient = percentDecode(rawRecipient).trim().takeIf { it.isNotEmpty() }
        val queryBody = extractQueryParam(rawQuery, "body")
            ?: fallbackBody?.trim()?.takeIf { it.isNotEmpty() }

        val clipboard = queryBody ?: decodedRecipient
        return InboundRoute.ComposeMessage(
            recipient = decodedRecipient,
            body = queryBody,
            targetUrl = VOICE_MESSAGES_URL,
            clipboardPrefill = clipboard,
            hasSharedMedia = false,
        )
    }

    private fun extractQueryParam(query: String, targetKey: String): String? {
        if (query.isEmpty()) return null
        for (pair in query.split('&')) {
            val eqIdx = pair.indexOf('=')
            val key = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            if (key.equals(targetKey, ignoreCase = true) && eqIdx >= 0) {
                return urlDecode(pair.substring(eqIdx + 1)).trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun normalizePhoneNumber(raw: String): String =
        buildString {
            for (ch in raw) {
                when {
                    ch.isDigit() -> append(ch)
                    ch == '+' && isEmpty() -> append(ch)
                    ch == '*' || ch == '#' -> append(ch)
                }
            }
        }

    private fun percentDecode(value: String): String =
        urlDecode(value.replace("+", "%2B"))

    private fun urlDecode(value: String): String =
        try {
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            value
        }
}
