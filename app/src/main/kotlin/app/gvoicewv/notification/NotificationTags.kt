package app.gvoicewv.notification

import app.gvoicewv.call.extractDialablePhoneNumber
import java.util.Locale

/**
 * Namespaces a web-notification tag with its owning account so two accounts that
 * happen to use the same tag cannot cancel or replace each other's notifications. A null/blank
 * account id (legacy single-account path) leaves the tag untouched.
 */
internal object NotificationTags {
    private const val PREFIX = "acct:"

    fun resolve(accountId: String?, tag: String): String =
        if (accountId.isNullOrBlank()) tag else "$PREFIX$accountId:$tag"

    /**
     * Derives a stable per-conversation tag for incoming message notifications so consecutive
     * messages from the same contact coalesce into one notification and one chat bubble instead
     * of spawning duplicates for each Google Voice per-message SHA-1 tag.
     */
    fun messageConversationTag(
        rawTitle: String,
        resolvedTitle: String,
        phoneNumber: String?,
        fallbackTag: String,
    ): String {
        val rawPhone = phoneNumber?.trim()?.takeIf { it.isNotEmpty() }
            ?: extractDialablePhoneNumber(rawTitle)
            ?: extractDialablePhoneNumber(resolvedTitle)
        if (rawPhone != null) {
            val digits = rawPhone.filter { it.isDigit() }
            val canonical = if (digits.length == 11 && digits.startsWith('1')) {
                digits.substring(1)
            } else {
                digits
            }
            if (canonical.length >= 7) {
                return "conv:tel:$canonical"
            }
        }

        val cleanTitle = BubbleAvatarPolicy.sanitizeContactName(resolvedTitle)
            .ifBlank { BubbleAvatarPolicy.sanitizeContactName(rawTitle) }
        if (cleanTitle.isNotBlank() && !BubbleAvatarPolicy.isGenericNotificationTitle(cleanTitle)) {
            return "conv:name:${cleanTitle.lowercase(Locale.ROOT)}"
        }

        return fallbackTag
    }
}