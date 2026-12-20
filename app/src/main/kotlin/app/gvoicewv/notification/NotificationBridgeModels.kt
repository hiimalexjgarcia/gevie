package app.gvoicewv.notification

import app.gvoicewv.call.extractDialablePhoneNumber
import app.gvoicewv.web.FlatJsonParser

enum class NotificationCategory {
    MESSAGES,
    VOICEMAIL,
    CALLS,
}

sealed interface BridgeIncomingAction {
    data class ShowNotification(
        val notifKey: String,
        val title: String,
        val body: String,
        val tag: String,
        val requireInteraction: Boolean,
        val category: NotificationCategory,
        val isMissedCall: Boolean = false,
        val phoneNumber: String? = null,
        val iconUrl: String? = null,
    ) : BridgeIncomingAction

    data class CloseNotification(
        val notifKey: String,
        val tag: String,
    ) : BridgeIncomingAction

    data class RequestPermission(
        val requestId: String,
    ) : BridgeIncomingAction

    data class ResolvedNotificationUrl(
        val requestId: String,
        val url: String?,
    ) : BridgeIncomingAction
}

/**
 * Pure-Kotlin parser and classifier for web notification messages received from the voice web
 * origin. Avoids `org.json.JSONObject` so unit tests run on plain JVM.
 */
object NotificationBridgeParser {
    private const val MAX_PAYLOAD_LENGTH = 16_384
    private const val MAX_KEY_LENGTH = 200
    private const val MAX_TITLE_LENGTH = 200
    private const val MAX_BODY_LENGTH = 1000
    private const val MAX_REQUEST_ID_LENGTH = 100
    private const val MAX_URL_LENGTH = 2048

    fun parse(rawJson: String): BridgeIncomingAction? {
        if (rawJson.isBlank() || rawJson.length > MAX_PAYLOAD_LENGTH) return null
        val fields = FlatJsonParser.parseObject(rawJson) ?: return null

        return when (fields["type"] as? String) {
            "show" -> {
                val notifKey = (fields["notifKey"] as? String)?.trim().orEmpty().take(MAX_KEY_LENGTH)
                if (notifKey.isBlank()) return null

                val rawTitle = (fields["title"] as? String).orEmpty().trim()
                val title = rawTitle.ifBlank { "Gevie" }.take(MAX_TITLE_LENGTH)
                val body = (fields["body"] as? String).orEmpty().take(MAX_BODY_LENGTH)
                val rawTag = (fields["tag"] as? String).orEmpty().trim()
                val tag = rawTag.ifBlank { "gv:$notifKey" }.take(MAX_KEY_LENGTH)
                val requireInteraction = fields["requireInteraction"] as? Boolean ?: false
                val category = classifyCategory(title, body, requireInteraction)
                val missedCall = isMissedCall(title, body, requireInteraction)
                val phoneNumber = extractPhoneNumber(title, body)
                val iconUrl = BubbleAvatarPolicy.normalizeAvatarUrl(
                    (fields["iconUrl"] as? String)?.take(MAX_URL_LENGTH),
                )

                BridgeIncomingAction.ShowNotification(
                    notifKey = notifKey,
                    title = title,
                    body = body,
                    tag = tag,
                    requireInteraction = requireInteraction,
                    category = category,
                    isMissedCall = missedCall,
                    phoneNumber = phoneNumber,
                    iconUrl = iconUrl,
                )
            }

            "close" -> {
                val notifKey = (fields["notifKey"] as? String)?.trim().orEmpty().take(MAX_KEY_LENGTH)
                val rawTag = (fields["tag"] as? String)?.trim().orEmpty()
                val tag = rawTag.ifBlank {
                    if (notifKey.isNotBlank()) "gv:$notifKey" else ""
                }.take(MAX_KEY_LENGTH)
                if (notifKey.isBlank() && tag.isBlank()) return null

                BridgeIncomingAction.CloseNotification(
                    notifKey = notifKey,
                    tag = tag,
                )
            }

            "request_permission" -> {
                val requestId = (fields["requestId"] as? String)?.trim().orEmpty().take(MAX_REQUEST_ID_LENGTH)
                if (requestId.isBlank()) return null
                BridgeIncomingAction.RequestPermission(requestId = requestId)
            }

            "resolved_url" -> {
                val requestId = (fields["requestId"] as? String)?.trim().orEmpty().take(MAX_REQUEST_ID_LENGTH)
                if (requestId.isBlank()) return null
                val url = (fields["url"] as? String)?.trim()?.take(MAX_URL_LENGTH)?.takeIf { it.isNotEmpty() }
                BridgeIncomingAction.ResolvedNotificationUrl(
                    requestId = requestId,
                    url = url,
                )
            }

            else -> null
        }
    }

    fun classifyCategory(
        title: String,
        body: String,
        requireInteraction: Boolean,
    ): NotificationCategory =
        when {
            title.startsWith("Voicemail", ignoreCase = true) -> NotificationCategory.VOICEMAIL
            requireInteraction ||
                title.startsWith("Call ", ignoreCase = true) ||
                body.equals("Missed call", ignoreCase = true) ||
                body.equals("Incoming call", ignoreCase = true) ||
                isMissedCall(title, body, requireInteraction) -> NotificationCategory.CALLS
            else -> NotificationCategory.MESSAGES
        }

    fun isMissedCall(
        title: String,
        body: String,
        requireInteraction: Boolean,
    ): Boolean {
        if (requireInteraction) return false
        return body.contains("missed call", ignoreCase = true) ||
            title.contains("missed call", ignoreCase = true)
    }

    fun extractPhoneNumber(title: String, body: String): String? =
        extractDialablePhoneNumber(title, body)

    fun fallbackUrlFor(categoryName: String?): String =
        when (categoryName) {
            NotificationCategory.VOICEMAIL.name -> "https://voice.google.com/u/0/voicemail"
            NotificationCategory.CALLS.name -> "https://voice.google.com/u/0/calls"
            else -> "https://voice.google.com/u/0/messages"
        }
}
