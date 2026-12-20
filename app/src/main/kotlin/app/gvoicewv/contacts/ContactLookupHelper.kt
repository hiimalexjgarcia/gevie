package app.gvoicewv.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import app.gvoicewv.call.extractDialablePhoneNumber
import app.gvoicewv.notification.BubbleAvatarPolicy
import app.gvoicewv.notification.NotificationAvatarFactory
import java.util.Locale

data class EnrichedContact(
    val displayName: String,
    val phoneNumber: String?,
    val icon: IconCompat?,
    val adaptiveIcon: IconCompat? = null,
)

/**
 * Queries Android [ContactsContract.PhoneLookup] (with a fallback display-name query against
 * [ContactsContract.Contacts]) when `READ_CONTACTS` is granted and enabled by the user to resolve
 * local display names, circular notification avatars, and adaptive bubble avatars. Results are
 * cached briefly in memory to avoid repeat queries.
 */
internal object ContactLookupHelper {

    private const val MAX_CACHE_ENTRIES = 100
    private const val CACHE_TTL_MS = 10L * 60L * 1000L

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
        val appContext = context.applicationContext
        val number = extractDialablePhoneNumber(title, body)
        if (number != null) {
            val phoneMatch = lookupCached("phone:$number") {
                queryPhoneLookup(appContext, number)
            }
            if (phoneMatch != null) return phoneMatch
        }

        val cleanName = BubbleAvatarPolicy.sanitizeContactName(title)
        if (BubbleAvatarPolicy.isLookupableContactName(cleanName)) {
            return lookupCached("name:${cleanName.lowercase(Locale.ROOT)}") {
                queryDisplayNameLookup(appContext, cleanName)
            }
        }
        return null
    }

    private inline fun lookupCached(cacheKey: String, query: () -> EnrichedContact?): EnrichedContact? {
        val now = System.currentTimeMillis()
        synchronized(cache) {
            val existing = cache[cacheKey]
            if (existing != null && now - existing.cachedAtMs < CACHE_TTL_MS) {
                return existing.contact
            }
        }

        val resolved = query()
        synchronized(cache) {
            cache[cacheKey] = CacheEntry(contact = resolved, cachedAtMs = now)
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
                ContactsContract.PhoneLookup._ID,
                ContactsContract.PhoneLookup.LOOKUP_KEY,
                ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.PHOTO_URI,
                ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
                ContactsContract.PhoneLookup.NUMBER,
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val idIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup._ID)
                val lookupKeyIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.LOOKUP_KEY)
                val nameIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                val photoIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.PHOTO_URI)
                val thumbIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI)
                val numIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.NUMBER)

                val displayName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                if (displayName.isEmpty()) return null
                val contactId = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getLong(idIdx) else -1L
                val lookupKey = if (lookupKeyIdx >= 0) cursor.getString(lookupKeyIdx) else null
                val contactLookupUri = if (contactId >= 0L && !lookupKey.isNullOrBlank()) {
                    ContactsContract.Contacts.getLookupUri(contactId, lookupKey)
                } else {
                    null
                }
                val photoUri = if (photoIdx >= 0) cursor.getString(photoIdx) else null
                val photoThumbnailUri = if (thumbIdx >= 0) cursor.getString(thumbIdx) else null
                val resolvedNumber = if (numIdx >= 0) {
                    cursor.getString(numIdx)?.trim().takeUnless { it.isNullOrEmpty() } ?: phoneNumber
                } else {
                    phoneNumber
                }
                val icons = loadContactAvatarIcons(
                    context = context,
                    contactLookupUri = contactLookupUri,
                    photoUriString = photoUri,
                    photoThumbnailUriString = photoThumbnailUri,
                )
                EnrichedContact(
                    displayName = displayName,
                    phoneNumber = resolvedNumber,
                    icon = icons?.circular,
                    adaptiveIcon = icons?.adaptive,
                )
            }
        }.getOrNull()

    private fun queryDisplayNameLookup(context: Context, cleanName: String): EnrichedContact? =
        runCatching {
            val projection = arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.LOOKUP_KEY,
                ContactsContract.Contacts.DISPLAY_NAME,
                ContactsContract.Contacts.PHOTO_URI,
                ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            )
            val selection = "${ContactsContract.Contacts.DISPLAY_NAME} = ? COLLATE NOCASE"
            val selectionArgs = arrayOf(cleanName)
            context.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.Contacts._ID)
                val lookupKeyIdx = cursor.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY)
                val nameIdx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                val photoIdx = cursor.getColumnIndex(ContactsContract.Contacts.PHOTO_URI)
                val thumbIdx = cursor.getColumnIndex(ContactsContract.Contacts.PHOTO_THUMBNAIL_URI)

                var bestDisplayName: String? = null
                var bestLookupUri: Uri? = null
                var bestPhotoUri: String? = null
                var bestThumbUri: String? = null

                while (cursor.moveToNext()) {
                    val displayName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    if (displayName.isEmpty()) continue
                    val contactId = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getLong(idIdx) else -1L
                    val lookupKey = if (lookupKeyIdx >= 0) cursor.getString(lookupKeyIdx) else null
                    val lookupUri = if (contactId >= 0L && !lookupKey.isNullOrBlank()) {
                        ContactsContract.Contacts.getLookupUri(contactId, lookupKey)
                    } else {
                        null
                    }
                    val photoUri = if (photoIdx >= 0) cursor.getString(photoIdx) else null
                    val thumbUri = if (thumbIdx >= 0) cursor.getString(thumbIdx) else null
                    val hasPhoto = !photoUri.isNullOrBlank() || !thumbUri.isNullOrBlank()

                    if (bestDisplayName == null || (hasPhoto && bestPhotoUri.isNullOrBlank() && bestThumbUri.isNullOrBlank())) {
                        bestDisplayName = displayName
                        bestLookupUri = lookupUri
                        bestPhotoUri = photoUri
                        bestThumbUri = thumbUri
                        if (hasPhoto) break
                    }
                }

                val resolvedName = bestDisplayName ?: return null
                val icons = loadContactAvatarIcons(
                    context = context,
                    contactLookupUri = bestLookupUri,
                    photoUriString = bestPhotoUri,
                    photoThumbnailUriString = bestThumbUri,
                )
                EnrichedContact(
                    displayName = resolvedName,
                    phoneNumber = null,
                    icon = icons?.circular,
                    adaptiveIcon = icons?.adaptive,
                )
            }
        }.getOrNull()

    private fun loadContactAvatarIcons(
        context: Context,
        contactLookupUri: Uri?,
        photoUriString: String?,
        photoThumbnailUriString: String?,
    ): NotificationAvatarFactory.AvatarIcons? {
        val resolver = context.contentResolver
        val bitmap = sequence {
            if (contactLookupUri != null) {
                yield(
                    runCatching {
                        ContactsContract.Contacts.openContactPhotoInputStream(resolver, contactLookupUri, true)
                    }.getOrNull(),
                )
            }
            if (!photoUriString.isNullOrBlank()) {
                yield(runCatching { resolver.openInputStream(Uri.parse(photoUriString)) }.getOrNull())
            }
            if (!photoThumbnailUriString.isNullOrBlank()) {
                yield(runCatching { resolver.openInputStream(Uri.parse(photoThumbnailUriString)) }.getOrNull())
            }
        }.firstNotNullOfOrNull { stream ->
            stream?.use { BitmapFactory.decodeStream(it) }
        } ?: return null

        return try {
            NotificationAvatarFactory.createFromBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }
}
