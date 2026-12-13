package app.gvoicewv.download

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

object DownloadFilenameResolver {

    private const val MAX_FILENAME_LENGTH = 120
    private val UNSAFE_CHARS = setOf('<', '>', ':', '"', '/', '\\', '|', '?', '*')
    private val GENERIC_ENDPOINTS = setOf("download", "downloads", "audio", "file", "export", "voicemail")

    private val MIME_TO_EXTENSION = mapOf(
        "audio/mpeg" to "mp3",
        "audio/mp3" to "mp3",
        "audio/wav" to "wav",
        "audio/x-wav" to "wav",
        "audio/ogg" to "ogg",
        "audio/mp4" to "m4a",
        "audio/m4a" to "m4a",
        "audio/amr" to "amr",
        "audio/aac" to "aac",
        "audio/flac" to "flac",
        "audio/webm" to "webm",
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/png" to "png",
        "image/gif" to "gif",
        "image/webp" to "webp",
        "image/heic" to "heic",
        "image/bmp" to "bmp",
        "image/avif" to "avif",
        "video/mp4" to "mp4",
        "video/3gpp" to "3gp",
        "video/webm" to "webm",
        "video/quicktime" to "mov",
        "application/pdf" to "pdf",
        "application/zip" to "zip",
        "text/vcard" to "vcf",
        "text/x-vcard" to "vcf",
        "text/plain" to "txt",
    )

    private val EXTENSION_TO_MIME = mapOf(
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "m4a" to "audio/mp4",
        "amr" to "audio/amr",
        "aac" to "audio/aac",
        "flac" to "audio/flac",
        "jpeg" to "image/jpeg",
        "jpg" to "image/jpeg",
        "png" to "image/png",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "heic" to "image/heic",
        "bmp" to "image/bmp",
        "avif" to "image/avif",
        "mp4" to "video/mp4",
        "3gp" to "video/3gpp",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
        "pdf" to "application/pdf",
        "zip" to "application/zip",
        "vcf" to "text/vcard",
        "txt" to "text/plain",
    )

    fun resolve(
        url: String?,
        contentDisposition: String?,
        mimeType: String?,
        defaultBaseName: String = "gevie-download",
    ): String {
        val fromDisposition = extractFromContentDisposition(contentDisposition)
        val candidate = fromDisposition ?: extractFromHttpUrl(url) ?: defaultBaseName
        return sanitizeFileName(candidate, mimeType, defaultBaseName)
    }

    fun sanitizeFileName(
        rawName: String,
        mimeType: String?,
        fallbackBase: String = "gevie-download",
    ): String {
        val lastSegment = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')

        var cleaned = buildString(lastSegment.length) {
            for (ch in lastSegment) {
                when {
                    ch.code < 0x20 || ch.code == 0x7F -> Unit
                    ch in UNSAFE_CHARS -> append('_')
                    else -> append(ch)
                }
            }
        }.trim { it.isWhitespace() || it == '.' }

        if (cleaned.isEmpty()) {
            cleaned = fallbackBase.trim { it.isWhitespace() || it == '.' }.ifEmpty { "gevie-download" }
        }

        val dotIdx = cleaned.lastIndexOf('.')
        if (dotIdx <= 0) {
            val ext = extensionForMimeType(mimeType)
            if (!ext.isNullOrEmpty()) {
                cleaned = "$cleaned.$ext"
            }
        }

        if (cleaned.length > MAX_FILENAME_LENGTH) {
            val extDot = cleaned.lastIndexOf('.')
            val ext = if (extDot > 0) cleaned.substring(extDot) else ""
            cleaned = if (ext.length in 2..16) {
                val maxStem = (MAX_FILENAME_LENGTH - ext.length).coerceAtLeast(1)
                cleaned.substring(0, maxStem) + ext
            } else {
                cleaned.substring(0, MAX_FILENAME_LENGTH)
            }
        }

        return cleaned
    }

    fun extensionForMimeType(mimeType: String?): String? {
        val clean = normalizeMime(mimeType) ?: return null
        return MIME_TO_EXTENSION[clean]
    }

    fun inferMimeType(fileName: String, rawMimeType: String?): String {
        val cleanRaw = normalizeMime(rawMimeType)
        if (cleanRaw != null && cleanRaw != "application/octet-stream") {
            return cleanRaw
        }
        val dotIdx = fileName.lastIndexOf('.')
        if (dotIdx > 0 && dotIdx < fileName.length - 1) {
            val ext = fileName.substring(dotIdx + 1).lowercase(Locale.ROOT)
            EXTENSION_TO_MIME[ext]?.let { return it }
        }
        return "application/octet-stream"
    }

    private fun normalizeMime(rawMimeType: String?): String? =
        rawMimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() && '/' in it }

    private fun extractFromContentDisposition(contentDisposition: String?): String? {
        val raw = contentDisposition?.trim().orEmpty()
        if (raw.isEmpty()) return null

        val params = splitSemicolonRespectingQuotes(raw)
        var extValue: String? = null
        var basicValue: String? = null

        for (part in params) {
            val eqIdx = part.indexOf('=')
            if (eqIdx <= 0) continue
            val name = part.substring(0, eqIdx).trim().lowercase(Locale.ROOT)
            val value = part.substring(eqIdx + 1).trim()
            when (name) {
                "filename*" -> {
                    val unquoted = unquoteValue(value)
                    val tickPairIdx = unquoted.indexOf("''")
                    val encoded = if (tickPairIdx >= 0) unquoted.substring(tickPairIdx + 2) else unquoted
                    val decoded = percentDecode(encoded).trim()
                    if (decoded.isNotEmpty()) extValue = decoded
                }
                "filename" -> {
                    val unquoted = unquoteValue(value).trim()
                    if (unquoted.isNotEmpty()) basicValue = unquoted
                }
            }
        }

        return extValue ?: basicValue
    }

    private fun splitSemicolonRespectingQuotes(input: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var escaped = false

        for (ch in input) {
            if (escaped) {
                current.append(ch)
                escaped = false
            } else if (ch == '\\' && inQuotes) {
                current.append(ch)
                escaped = true
            } else if (ch == '"') {
                current.append(ch)
                inQuotes = !inQuotes
            } else if (ch == ';' && !inQuotes) {
                parts.add(current.toString())
                current.setLength(0)
            } else {
                current.append(ch)
            }
        }
        parts.add(current.toString())
        return parts
    }

    private fun unquoteValue(value: String): String {
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
            return value.substring(1, value.length - 1).replace("\\\"", "\"")
        }
        return value
    }

    private fun extractFromHttpUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null

        val uri = try {
            URI(trimmed)
        } catch (_: IllegalArgumentException) {
            return null
        }

        val path = uri.rawPath.orEmpty().trimEnd('/')
        if (path.isEmpty()) return null
        val segment = percentDecode(path.substringAfterLast('/')).trim()
        if (segment.isEmpty()) return null

        val lowerSegment = segment.lowercase(Locale.ROOT)
        if (lowerSegment in GENERIC_ENDPOINTS && segment.lastIndexOf('.') <= 0) {
            return null
        }
        return segment
    }

    private fun percentDecode(value: String): String =
        try {
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            value
        }
}