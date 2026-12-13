package app.gvoicewv.intent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.IntentCompat
import java.io.ByteArrayOutputStream
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class StagedMediaFile(
    val name: String,
    val mimeType: String,
    val base64Data: String,
)

/**
 * Extracts and safely encodes single (`ACTION_SEND`) or multiple (`ACTION_SEND_MULTIPLE`)
 * shared images off the main thread for injection into the web composer.
 */
internal object SharedMediaStager {
    private const val MAX_IMAGES = 5
    private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024

    fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val uris = when (intent.action) {
            IntentRouter.ACTION_SEND -> {
                listOfNotNull(
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java),
                )
            }

            IntentRouter.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    .orEmpty()
            }

            else -> emptyList()
        }
        return uris.distinct().take(MAX_IMAGES)
    }

    fun readAndEncode(context: Context, uris: List<Uri>): List<StagedMediaFile> {
        if (uris.isEmpty()) return emptyList()
        val resolver = context.applicationContext.contentResolver
        val staged = mutableListOf<StagedMediaFile>()

        for ((idx, uri) in uris.take(MAX_IMAGES).withIndex()) {
            val rawMime = resolver.getType(uri)?.lowercase(Locale.ROOT)?.trim()
            val name = queryDisplayName(context, uri) ?: "shared_image_${idx + 1}.jpg"
            val resolvedMime = when {
                rawMime != null && rawMime.startsWith("image/") -> rawMime
                name.endsWith(".png", ignoreCase = true) -> "image/png"
                name.endsWith(".gif", ignoreCase = true) -> "image/gif"
                name.endsWith(".webp", ignoreCase = true) -> "image/webp"
                name.endsWith(".heic", ignoreCase = true) -> "image/heic"
                name.endsWith(".heif", ignoreCase = true) -> "image/heif"
                rawMime == null -> "image/jpeg"
                else -> continue
            }

            val bytes = readBoundedBytes(context, uri) ?: continue
            if (bytes.isEmpty()) continue
            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            staged.add(
                StagedMediaFile(
                    name = name,
                    mimeType = resolvedMime,
                    base64Data = base64,
                ),
            )
        }
        return staged
    }

    fun toJsonArrayString(files: List<StagedMediaFile>): String {
        val array = JSONArray()
        for (file in files) {
            array.put(
                JSONObject()
                    .put("name", file.name)
                    .put("mimeType", file.mimeType)
                    .put("base64Data", file.base64Data),
            )
        }
        return array.toString()
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
        }.getOrNull()

    private fun readBoundedBytes(context: Context, uri: Uri): ByteArray? =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_IMAGE_BYTES) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull()
}
