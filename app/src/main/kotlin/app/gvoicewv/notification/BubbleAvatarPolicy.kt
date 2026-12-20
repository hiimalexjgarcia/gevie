package app.gvoicewv.notification

import app.gvoicewv.web.OriginPolicy
import java.net.URI
import java.util.Locale
import kotlin.math.abs

/**
 * Pure-JVM rules for sanitizing contact names, deriving deterministic fallback avatar styling,
 * validating contact avatar URLs, and verifying Google Voice conversation URLs.
 */
internal object BubbleAvatarPolicy {

    private const val MAX_AVATAR_URL_LENGTH = 2048

    private val BIDI_FORMAT_CHARS = setOf(
        '\u200E',
        '\u200F',
        '\u202A',
        '\u202B',
        '\u202C',
        '\u202D',
        '\u202E',
        '\u2066',
        '\u2067',
        '\u2068',
        '\u2069',
    )

    private val NOTIFICATION_PREFIXES = listOf(
        "new text message from ",
        "message from ",
        "voicemail from ",
        "call from ",
        "missed call from ",
    )

    private val NON_LOOKUPABLE_NAMES = setOf(
        "gevie",
        "google voice",
        "voicemail",
        "incoming call",
        "missed call",
        "unknown",
        "unknown caller",
    )

    private val AVATAR_PALETTE = intArrayOf(
        0xFF7C3AED.toInt(),
        0xFF2563EB.toInt(),
        0xFF0D9488.toInt(),
        0xFF16A34A.toInt(),
        0xFFD97706.toInt(),
        0xFFDC2626.toInt(),
        0xFFDB2777.toInt(),
        0xFF4F46E5.toInt(),
    )

    private val REJECTED_AVATAR_TOKENS = listOf(
        "default-user",
        "silhouette",
        "no_photo",
        "avatar_anonymous",
        "voice_logo",
        "/images/branding/",
    )

    private val ITEM_ID_QUERY_REGEX = Regex("""(?:^|&)itemId=[^&#]+""", RegexOption.IGNORE_CASE)
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun sanitizeContactName(raw: String): String {
        val stripped = buildString(raw.length) {
            for (ch in raw) {
                if (ch !in BIDI_FORMAT_CHARS) {
                    append(ch)
                }
            }
        }
        var cleaned = stripped.trim()
        val lower = cleaned.lowercase(Locale.ROOT)
        for (prefix in NOTIFICATION_PREFIXES) {
            if (lower.startsWith(prefix)) {
                cleaned = cleaned.substring(prefix.length).trim()
                break
            }
        }
        cleaned = cleaned.trimEnd(':').trim()
        return WHITESPACE_REGEX.replace(cleaned, " ")
    }

    fun isGenericNotificationTitle(sanitized: String): Boolean =
        sanitized.trim().lowercase(Locale.ROOT) in NON_LOOKUPABLE_NAMES

    fun isLookupableContactName(raw: String): Boolean {
        val sanitized = sanitizeContactName(raw)
        if (sanitized.length < 2) return false
        if (sanitized.none { it.isLetter() }) return false
        return !isGenericNotificationTitle(sanitized)
    }

    fun extractAvatarInitials(raw: String): String? {
        if (!isLookupableContactName(raw)) return null
        val sanitized = sanitizeContactName(raw)
        val letterStarts = sanitized.split(' ').mapNotNull { token ->
            token.firstOrNull { it.isLetter() }
        }
        return when {
            letterStarts.size >= 2 -> {
                val first = letterStarts.first().uppercaseChar()
                val last = letterStarts.last().uppercaseChar()
                "$first$last"
            }
            letterStarts.size == 1 -> letterStarts.first().uppercaseChar().toString()
            else -> null
        }
    }

    fun deterministicAvatarColor(seed: String): Int {
        if (!isLookupableContactName(seed)) return NotificationHelper.BRAND_COLOR
        val sanitized = sanitizeContactName(seed).lowercase(Locale.ROOT)
        val hash = sanitized.hashCode()
        val positiveHash = if (hash == Int.MIN_VALUE) 0 else abs(hash)
        return AVATAR_PALETTE[positiveHash % AVATAR_PALETTE.size]
    }

    fun normalizeAvatarUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        if (withScheme.length > MAX_AVATAR_URL_LENGTH) return null
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.userInfo != null) return null
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
        val allowedHost = host.endsWith(".googleusercontent.com") ||
            host.endsWith(".ggpht.com") ||
            host == "contacts.google.com"
        if (!allowedHost) return null
        val pathLower = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
        val queryLower = uri.rawQuery.orEmpty().lowercase(Locale.ROOT)
        for (token in REJECTED_AVATAR_TOKENS) {
            if (pathLower.contains(token) || queryLower.contains(token)) {
                return null
            }
        }
        return withScheme
    }

    fun isAllowedAvatarUrl(rawUrl: String?): Boolean = normalizeAvatarUrl(rawUrl) != null

    fun isValidVoiceConversationUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        if (OriginPolicy.classify(rawUrl) != OriginPolicy.Destination.VOICE_APP) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
        if (!path.contains("/messages")) return false
        val query = uri.rawQuery.orEmpty()
        return ITEM_ID_QUERY_REGEX.containsMatchIn(query)
    }
}
