package app.gvoicewv.web

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Classifies outbound and inbound navigation URLs so the web app and required auth endpoints
 * remain inside the embedded engine while third-party links and system schemes stay isolated.
 */
object OriginPolicy {
    const val VOICE_ORIGIN = "https://voice.google.com"
    const val VOICE_HOST = "voice.google.com"
    const val VOICE_HOME_URL = "https://voice.google.com/landing"

    enum class Destination {
        VOICE_APP,
        AUTH_OR_INFRA,
        EXTERNAL_BROWSER,
        SYSTEM_INTENT,
        BLOCKED,
    }

    private val SYSTEM_INTENT_SCHEMES = setOf("tel", "mailto", "sms", "smsto", "geo")

    private val BLOCKED_SCHEMES = setOf("javascript", "file", "content", "intent", "data", "about", "market")

    private val AUTH_INFRA_HOSTS = setOf(
        "accounts.google.com",
        "myaccount.google.com",
        "gds.google.com",
        "ogs.google.com",
        "ssl.gstatic.com",
        "www.gstatic.com",
        "fonts.gstatic.com",
        "lh3.googleusercontent.com",
        "accounts.youtube.com",
        "ogs.youtube.com",
    )

    fun classify(rawUrl: String?): Destination {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return Destination.BLOCKED

        val schemePrefix = extractScheme(trimmed) ?: return Destination.BLOCKED
        if (schemePrefix in BLOCKED_SCHEMES) return Destination.BLOCKED
        if (schemePrefix in SYSTEM_INTENT_SCHEMES) {
            return if (trimmed.length > schemePrefix.length + 1) {
                Destination.SYSTEM_INTENT
            } else {
                Destination.BLOCKED
            }
        }

        if (schemePrefix != "http" && schemePrefix != "https") {
            return Destination.BLOCKED
        }

        val uri = parseHttpUri(trimmed) ?: return Destination.BLOCKED
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return Destination.BLOCKED

        if (schemePrefix == "http") {
            return if (isProtectedDomain(host)) {
                Destination.BLOCKED
            } else {
                Destination.EXTERNAL_BROWSER
            }
        }

        return when {
            host == VOICE_HOST -> Destination.VOICE_APP
            host == "www.google.com" -> {
                val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
                if (path.startsWith("/recaptcha") ||
                    path.startsWith("/accounts") ||
                    path.startsWith("/signin")
                ) {
                    Destination.AUTH_OR_INFRA
                } else {
                    Destination.EXTERNAL_BROWSER
                }
            }
            host == "play.google.com" -> {
                val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
                if (path.startsWith("/store")) {
                    Destination.EXTERNAL_BROWSER
                } else {
                    Destination.AUTH_OR_INFRA
                }
            }
            host == "workspace.google.com" -> {
                val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
                if (path.contains("/products/voice") || path.startsWith("/signup/voice")) {
                    Destination.AUTH_OR_INFRA
                } else {
                    Destination.EXTERNAL_BROWSER
                }
            }
            host in AUTH_INFRA_HOSTS -> Destination.AUTH_OR_INFRA
            else -> Destination.EXTERNAL_BROWSER
        }
    }

    /**
     * Unwraps outbound redirector links (`/url?q=...`) so external links open directly at their
     * target URL while rejecting smuggled non-HTTP(S) schemes.
     */
    fun unwrapRedirect(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val uri = parseHttpUri(trimmed) ?: return rawUrl
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return rawUrl

        val host = uri.host?.lowercase(Locale.ROOT) ?: return rawUrl
        val path = uri.rawPath.orEmpty()
        if ((host != "www.google.com" && host != "google.com") || path != "/url") {
            return rawUrl
        }

        val query = uri.rawQuery.orEmpty()
        if (query.isEmpty()) return rawUrl

        val innerRaw = extractQueryParam(query, "q") ?: extractQueryParam(query, "url") ?: return rawUrl
        val decoded = try {
            URLDecoder.decode(innerRaw, StandardCharsets.UTF_8.name()).trim()
        } catch (_: IllegalArgumentException) {
            return rawUrl
        }
        val lowerDecoded = decoded.lowercase(Locale.ROOT)
        if (!lowerDecoded.startsWith("https://") && !lowerDecoded.startsWith("http://")) {
            return rawUrl
        }
        return if (classify(decoded) != Destination.BLOCKED) decoded else rawUrl
    }

    /**
     * Returns true when [historyUrls] before [currentIndex] contains at least one meaningful
     * in-app destination rather than only initial landing/auth redirects.
     */
    fun hasMeaningfulBackHistory(historyUrls: List<String>, currentIndex: Int): Boolean {
        if (currentIndex <= 0 || historyUrls.isEmpty()) return false
        val limit = minOf(currentIndex, historyUrls.size)
        for (i in 0 until limit) {
            if (!isTransientBackUrl(historyUrls[i])) {
                return true
            }
        }
        return false
    }

    private fun isTransientBackUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.equals("about:blank", ignoreCase = true)) return true
        val uri = parseHttpUri(trimmed) ?: return true
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)

        return when {
            host == VOICE_HOST && (path.isEmpty() || path == "/" || path.startsWith("/landing")) -> true
            host == "workspace.google.com" &&
                (path.contains("/products/voice") || path.startsWith("/signup/voice")) -> true
            host == "accounts.google.com" || host == "accounts.youtube.com" -> true
            else -> false
        }
    }

    private fun extractQueryParam(query: String, targetKey: String): String? {
        for (pair in query.split('&')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = pair.substring(0, eqIdx)
            if (key.equals(targetKey, ignoreCase = true)) {
                return pair.substring(eqIdx + 1)
            }
        }
        return null
    }

    /**
     * Detects embedded WebView auth blocks (403 disallowed_useragent / signin rejected)
     * so the UI can surface an external-browser fallback banner.
     */
    fun isAuthRejection(rawUrl: String?, statusCode: Int? = null): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val uri = parseHttpUri(trimmed) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false

        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        val lowerUrl = trimmed.lowercase(Locale.ROOT)
        if (lowerUrl.contains("disallowed_useragent") && isProtectedDomain(host)) {
            return true
        }

        if (host == "accounts.google.com") {
            val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
            if (statusCode == 403 || path.contains("/signin/rejected")) {
                return true
            }
        }
        return false
    }

    private fun isProtectedDomain(host: String): Boolean =
        host == "google.com" ||
            host.endsWith(".google.com") ||
            host.endsWith(".gstatic.com") ||
            host.endsWith(".googleusercontent.com") ||
            host == "accounts.youtube.com" ||
            host == "ogs.youtube.com"

    /**
     * Returns true only for HTTPS URLs hosted on protected first-party domains where attaching
     * WebView session cookies to an authenticated download request is appropriate.
     */
    fun shouldAttachSessionCookies(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val uri = parseHttpUri(trimmed) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return false
        return isProtectedDomain(host)
    }

    private fun extractScheme(rawUrl: String): String? {
        val colonIdx = rawUrl.indexOf(':')
        if (colonIdx <= 0) return null
        val candidate = rawUrl.substring(0, colonIdx).lowercase(Locale.ROOT)
        return if (candidate.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) {
            candidate
        } else {
            null
        }
    }

    private fun parseHttpUri(rawUrl: String): URI? =
        try {
            URI(rawUrl)
        } catch (_: IllegalArgumentException) {
            null
        }
}
