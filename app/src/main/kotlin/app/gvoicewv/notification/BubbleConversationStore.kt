package app.gvoicewv.notification

import androidx.core.graphics.drawable.IconCompat
import java.util.Locale

/**
 * Thread-safe bounded in-memory cache associating notification `(accountId, tag)` pairs and
 * sender keys with resolved Google Voice conversation URLs and contact avatar icons.
 */
internal object BubbleConversationStore {

    private const val MAX_ENTRIES = 64
    private const val MAX_WEB_TAG_MAPPINGS = 256

    private data class WebTagMapping(
        val accountId: String?,
        val webTag: String,
        val conversationTag: String,
    )

    data class Entry(
        val rawTitle: String,
        val displayName: String,
        val phoneNumber: String?,
        val messageSnippet: String,
        val conversationUrl: String?,
        val senderIcon: IconCompat?,
        val adaptiveIcon: IconCompat?,
    )

    private val lock = Any()

    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > MAX_ENTRIES
    }

    private val senderUrls = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_ENTRIES
    }

    private val openBubbleCounts = mutableMapOf<String, Int>()
    private val suppressedCloseUntilMs = mutableMapOf<String, Long>()
    private val activeWebTagsByConversation = mutableMapOf<String, MutableSet<String>>()
    private val webTagToConversationTag = object : LinkedHashMap<String, WebTagMapping>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WebTagMapping>?): Boolean {
            if (size <= MAX_WEB_TAG_MAPPINGS || eldest == null) return false
            val evicted = eldest.value
            val convKey = entryKey(evicted.accountId, evicted.conversationTag)
            val activeSet = activeWebTagsByConversation[convKey]
            if (activeSet != null) {
                activeSet.remove(evicted.webTag)
                if (activeSet.isEmpty()) {
                    activeWebTagsByConversation.remove(convKey)
                }
            }
            return true
        }
    }

    fun recordMetadata(
        accountId: String?,
        tag: String,
        rawTitle: String,
        displayName: String,
        phoneNumber: String?,
        messageSnippet: String,
        senderIcon: IconCompat?,
        adaptiveIcon: IconCompat?,
    ) {
        if (tag.isBlank()) return
        val key = entryKey(accountId, tag)
        synchronized(lock) {
            val existingUrl = entries[key]?.conversationUrl
            entries[key] = Entry(
                rawTitle = rawTitle,
                displayName = displayName,
                phoneNumber = phoneNumber,
                messageSnippet = messageSnippet,
                conversationUrl = existingUrl,
                senderIcon = senderIcon,
                adaptiveIcon = adaptiveIcon,
            )
        }
    }

    fun recordConversationUrl(
        accountId: String?,
        tag: String?,
        senderKey: String?,
        url: String?,
    ) {
        val cleanUrl = url?.trim().takeIf { BubbleAvatarPolicy.isValidVoiceConversationUrl(it) } ?: return
        synchronized(lock) {
            if (!tag.isNullOrBlank()) {
                val key = entryKey(accountId, tag)
                val existing = entries[key]
                entries[key] = if (existing != null) {
                    existing.copy(conversationUrl = cleanUrl)
                } else {
                    Entry(
                        rawTitle = senderKey.orEmpty(),
                        displayName = senderKey.orEmpty(),
                        phoneNumber = null,
                        messageSnippet = "",
                        conversationUrl = cleanUrl,
                        senderIcon = null,
                        adaptiveIcon = null,
                    )
                }
            }
            val normalizedSender = senderUrlKey(accountId, senderKey)
            if (normalizedSender != null) {
                senderUrls[normalizedSender] = cleanUrl
            }
        }
    }

    fun get(accountId: String?, tag: String?): Entry? {
        if (tag.isNullOrBlank()) return null
        val key = entryKey(accountId, tag)
        synchronized(lock) {
            return entries[key]
        }
    }

    fun getUrlForTag(accountId: String?, tag: String?): String? {
        if (tag.isNullOrBlank()) return null
        val key = entryKey(accountId, tag)
        synchronized(lock) {
            return entries[key]?.conversationUrl
        }
    }

    fun getFallbackUrlForSender(accountId: String?, senderKey: String?): String? {
        val normalizedSender = senderUrlKey(accountId, senderKey) ?: return null
        synchronized(lock) {
            return senderUrls[normalizedSender]
        }
    }

    fun markBubbleOpen(accountId: String?, tag: String?) {
        if (tag.isNullOrBlank()) return
        val key = entryKey(accountId, tag)
        synchronized(lock) {
            openBubbleCounts[key] = (openBubbleCounts[key] ?: 0) + 1
        }
    }

    fun markBubbleClosed(accountId: String?, tag: String?) {
        if (tag.isNullOrBlank()) return
        val key = entryKey(accountId, tag)
        synchronized(lock) {
            val next = (openBubbleCounts[key] ?: 0) - 1
            if (next <= 0) {
                openBubbleCounts.remove(key)
            } else {
                openBubbleCounts[key] = next
            }
        }
    }

    fun suppressWebCloseTemporarily(
        accountId: String?,
        tag: String?,
        durationMs: Long = 5_000L,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (tag.isNullOrBlank() || durationMs <= 0L) return
        val key = entryKey(accountId, tag)
        val until = nowMs + durationMs
        synchronized(lock) {
            val existing = suppressedCloseUntilMs[key] ?: 0L
            suppressedCloseUntilMs[key] = maxOf(existing, until)
        }
    }

    fun shouldSuppressWebClose(
        accountId: String?,
        tag: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (tag.isNullOrBlank()) return false
        val key = entryKey(accountId, tag)
        synchronized(lock) {
            if ((openBubbleCounts[key] ?: 0) > 0) return true
            val until = suppressedCloseUntilMs[key] ?: return false
            if (nowMs < until) {
                return true
            }
            suppressedCloseUntilMs.remove(key)
            return false
        }
    }

    fun registerWebTag(accountId: String?, webTag: String, conversationTag: String) {
        if (webTag.isBlank() || conversationTag.isBlank()) return
        val webKey = entryKey(accountId, webTag)
        val convKey = entryKey(accountId, conversationTag)
        synchronized(lock) {
            val previous = webTagToConversationTag[webKey]
            if (previous != null && previous.conversationTag != conversationTag) {
                val oldConvKey = entryKey(previous.accountId, previous.conversationTag)
                activeWebTagsByConversation[oldConvKey]?.let { oldSet ->
                    oldSet.remove(webTag)
                    if (oldSet.isEmpty()) {
                        activeWebTagsByConversation.remove(oldConvKey)
                    }
                }
            }
            webTagToConversationTag[webKey] = WebTagMapping(
                accountId = accountId,
                webTag = webTag,
                conversationTag = conversationTag,
            )
            activeWebTagsByConversation.getOrPut(convKey) { mutableSetOf() }.add(webTag)
        }
    }

    fun onWebTagClosed(accountId: String?, webTag: String): String? {
        if (webTag.isBlank()) return null
        val webKey = entryKey(accountId, webTag)
        synchronized(lock) {
            val mapping = webTagToConversationTag.remove(webKey) ?: return webTag
            val convKey = entryKey(accountId, mapping.conversationTag)
            val activeSet = activeWebTagsByConversation[convKey]
            if (activeSet != null) {
                activeSet.remove(webTag)
                if (activeSet.isNotEmpty()) {
                    return null
                }
                activeWebTagsByConversation.remove(convKey)
            }
            return mapping.conversationTag
        }
    }

    fun clearActiveWebTags(accountId: String?, conversationTag: String?) {
        if (conversationTag.isNullOrBlank()) return
        val convKey = entryKey(accountId, conversationTag)
        synchronized(lock) {
            val removed = activeWebTagsByConversation.remove(convKey) ?: return
            for (webTag in removed) {
                webTagToConversationTag.remove(entryKey(accountId, webTag))
            }
        }
    }

    internal fun clearAll() {
        synchronized(lock) {
            entries.clear()
            senderUrls.clear()
            openBubbleCounts.clear()
            suppressedCloseUntilMs.clear()
            activeWebTagsByConversation.clear()
            webTagToConversationTag.clear()
        }
    }

    private fun entryKey(accountId: String?, tag: String): String =
        "${accountId.orEmpty()}|$tag"

    private fun senderUrlKey(accountId: String?, senderKey: String?): String? {
        val sanitized = BubbleAvatarPolicy.sanitizeContactName(senderKey.orEmpty())
            .lowercase(Locale.ROOT)
        if (sanitized.isEmpty()) return null
        return "${accountId.orEmpty()}|$sanitized"
    }
}
