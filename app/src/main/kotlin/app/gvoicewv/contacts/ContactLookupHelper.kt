package app.gvoicewv.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import app.gvoicewv.call.extractDialablePhoneNumber

data class EnrichedContact(
    val displayName: String,
    val phoneNumber: String?,
    val icon: IconCompat?,
)

/**
 * Queries Android [ContactsContract.PhoneLookup] (when `READ_CONTACTS` is granted and enabled by
 * the user) to resolve local display names and circular avatars for phone numbers surfaced by
 * web notifications. Results are cached briefly in memory to avoid repeat queries.
 */
internal object ContactLookupHelper {

    private const val MAX_CACHE_ENTRIES = 100
    private const val CACHE_TTL_MS = 10L * 60L * 1000L
    private const val AVATAR_SIZE_PX = 128

    private data class CacheEntry(
        val contact: EnrichedContact?,
        val cachedAtMs: Long,
    )

    private val cache = object : LinkedHashMap<String, CacheEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun normalizeLookupNumber(raw: String): String? = extractDialablePhoneNumber(raw)

    fun hasReadContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Looks up a matching local contact off the main thread. Safe to call when disabled or without
     * permission (returns `null` immediately).
     */
    fun lookup(
        context: Context,
        enabled: Boolean,
        title: String,
        body: String,
    ): EnrichedContact? {
        if (!enabled || !hasReadContactsPermission(context)) return null
        val number = extractDialablePhoneNumber(title, body) ?: return null
        val now = System.currentTimeMillis()
        synchronized(cache) {
            val existing = cache[number]
            if (existing != null && now - existing.cachedAtMs < CACHE_TTL_MS) {
                return existing.contact
            }
        }

        val resolved = queryPhoneLookup(context.applicationContext, number)
        synchronized(cache) {
            cache[number] = CacheEntry(contact = resolved, cachedAtMs = now)
        }
        return resolved
    }

    private fun queryPhoneLookup(context: Context, phoneNumber: String): EnrichedContact? =
        runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber),
            )
            val projection = arrayOf(
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.PHOTO_URI,
                ContactsContract.PhoneLookup.NUMBER,
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val nameIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                val photoIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.PHOTO_URI)
                val numIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.NUMBER)

                val displayName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                if (displayName.isEmpty()) return null
                val photoUri = if (photoIdx >= 0) cursor.getString(photoIdx) else null
                val resolvedNumber = if (numIdx >= 0) {
                    cursor.getString(numIdx)?.trim().takeUnless { it.isNullOrEmpty() } ?: phoneNumber
                } else {
                    phoneNumber
                }
                val icon = loadCircularAvatar(context, photoUri)
                EnrichedContact(
                    displayName = displayName,
                    phoneNumber = resolvedNumber,
                    icon = icon,
                )
            }
        }.getOrNull()

    private fun loadCircularAvatar(context: Context, photoUriString: String?): IconCompat? {
        if (photoUriString.isNullOrBlank()) return null
        return runCatching {
            val uri = Uri.parse(photoUriString)
            val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: return null
            val circular = toCircularBitmap(bitmap)
            if (circular !== bitmap) {
                bitmap.recycle()
            }
            IconCompat.createWithBitmap(circular)
        }.getOrNull()
    }

    private fun toCircularBitmap(source: Bitmap): Bitmap {
        val scaled = if (source.width != AVATAR_SIZE_PX || source.height != AVATAR_SIZE_PX) {
            Bitmap.createScaledBitmap(source, AVATAR_SIZE_PX, AVATAR_SIZE_PX, true)
        } else {
            source
        }
        val output = Bitmap.createBitmap(AVATAR_SIZE_PX, AVATAR_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = Rect(0, 0, AVATAR_SIZE_PX, AVATAR_SIZE_PX)
        canvas.drawARGB(0, 0, 0, 0)
        canvas.drawCircle(
            AVATAR_SIZE_PX / 2f,
            AVATAR_SIZE_PX / 2f,
            AVATAR_SIZE_PX / 2f,
            paint,
        )
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(scaled, rect, rect, paint)
        if (scaled !== source) {
            scaled.recycle()
        }
        return output
    }
}
