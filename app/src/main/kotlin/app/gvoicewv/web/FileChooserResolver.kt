package app.gvoicewv.web

import java.util.Locale

enum class VisualMediaFilter {
    IMAGE_ONLY,
    VIDEO_ONLY,
    IMAGE_AND_VIDEO,
}

sealed interface FileChooserSpec {
    val allowMultiple: Boolean

    data class VisualMedia(
        val filter: VisualMediaFilter,
        override val allowMultiple: Boolean,
    ) : FileChooserSpec

    data class GenericContent(
        val mimeType: String,
        override val allowMultiple: Boolean,
    ) : FileChooserSpec
}

/**
 * Pure-Kotlin mapper from `<input type="file" accept="...">` parameters into either
 * an Android Photo Picker specification or a generic `GetContent` MIME filter.
 */
object FileChooserResolver {

    private val EXTENSION_TO_MIME = mapOf(
        ".jpg" to "image/*",
        ".jpeg" to "image/*",
        ".png" to "image/*",
        ".gif" to "image/*",
        ".webp" to "image/*",
        ".heic" to "image/*",
        ".heif" to "image/*",
        ".bmp" to "image/*",
        ".avif" to "image/*",
        ".mp4" to "video/*",
        ".webm" to "video/*",
        ".mov" to "video/*",
        ".3gp" to "video/*",
        ".mkv" to "video/*",
        ".m4v" to "video/*",
        ".mp3" to "audio/*",
        ".wav" to "audio/*",
        ".ogg" to "audio/*",
        ".m4a" to "audio/*",
        ".aac" to "audio/*",
        ".amr" to "audio/*",
        ".pdf" to "application/pdf",
    )

    fun resolve(acceptTypes: List<String>, allowMultiple: Boolean): FileChooserSpec {
        val normalized = acceptTypes
            .asSequence()
            .flatMap { it.split(',').asSequence() }
            .map { it.substringBefore(';').trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .map { token -> EXTENSION_TO_MIME[token] ?: token }
            .filter { it != "*/*" }
            .distinct()
            .toList()

        if (normalized.isNotEmpty()) {
            val allImage = normalized.all { it.startsWith("image/") }
            if (allImage) {
                return FileChooserSpec.VisualMedia(VisualMediaFilter.IMAGE_ONLY, allowMultiple)
            }
            val allVideo = normalized.all { it.startsWith("video/") }
            if (allVideo) {
                return FileChooserSpec.VisualMedia(VisualMediaFilter.VIDEO_ONLY, allowMultiple)
            }
            val allVisual = normalized.all { it.startsWith("image/") || it.startsWith("video/") }
            if (allVisual) {
                return FileChooserSpec.VisualMedia(VisualMediaFilter.IMAGE_AND_VIDEO, allowMultiple)
            }
        }

        val single = normalized.singleOrNull()
        val mimeType = if (single != null && isValidMimeType(single)) single else "*/*"
        return FileChooserSpec.GenericContent(mimeType = mimeType, allowMultiple = allowMultiple)
    }

    fun supportsCameraCapture(spec: FileChooserSpec): Boolean =
        when (spec) {
            is FileChooserSpec.VisualMedia -> {
                spec.filter == VisualMediaFilter.IMAGE_ONLY ||
                    spec.filter == VisualMediaFilter.IMAGE_AND_VIDEO
            }
            is FileChooserSpec.GenericContent -> {
                spec.mimeType == "*/*" || spec.mimeType.startsWith("image/")
            }
        }

    private fun isValidMimeType(candidate: String): Boolean {
        val slashIdx = candidate.indexOf('/')
        return slashIdx > 0 && slashIdx < candidate.length - 1
    }
}
