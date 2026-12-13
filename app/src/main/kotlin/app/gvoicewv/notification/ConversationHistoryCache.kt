package app.gvoicewv.notification

/**
 * Thread-safe bounded cache of recent messages per `(accountId, conversationKey)` so
 * `MessagingStyle` notifications stack consecutive messages and reflect inline replies.
 */
internal object ConversationHistoryCache {

    private const val MAX_CONVERSATIONS = 40
    private const val MAX_MESSAGES_PER_CONVERSATION = 6
    private const val DEDUPE_WINDOW_MS = 5_000L

    data class CachedMessage(
        val sender: String,
        val text: String,
        val timestampMs: Long,
        val isSelf: Boolean,
    )

    private val lock = Any()
    private val history = object : LinkedHashMap<String, MutableList<CachedMessage>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableList<CachedMessage>>?): Boolean =
            size > MAX_CONVERSATIONS
    }

    fun recordIncoming(
        accountId: String?,
        conversationKey: String,
        sender: String,
        text: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): List<CachedMessage> =
        append(
            accountId = accountId,
            conversationKey = conversationKey,
            message = CachedMessage(
                sender = sender.trim().ifBlank { "Gevie" },
                text = text.trim(),
                timestampMs = timestampMs,
                isSelf = false,
            ),
        )

    fun recordOutgoingReply(
        accountId: String?,
        conversationKey: String,
        selfName: String,
        text: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): List<CachedMessage> =
        append(
            accountId = accountId,
            conversationKey = conversationKey,
            message = CachedMessage(
                sender = selfName.trim().ifBlank { "You" },
                text = text.trim(),
                timestampMs = timestampMs,
                isSelf = true,
            ),
        )

    fun messagesFor(accountId: String?, conversationKey: String): List<CachedMessage> {
        val key = compositeKey(accountId, conversationKey)
        synchronized(lock) {
            return history[key]?.toList().orEmpty()
        }
    }

    fun clear(accountId: String?, conversationKey: String) {
        val key = compositeKey(accountId, conversationKey)
        synchronized(lock) {
            history.remove(key)
        }
    }

    internal fun clearAll() {
        synchronized(lock) {
            history.clear()
        }
    }

    private fun append(
        accountId: String?,
        conversationKey: String,
        message: CachedMessage,
    ): List<CachedMessage> {
        val key = compositeKey(accountId, conversationKey)
        synchronized(lock) {
            val list = history.getOrPut(key) { mutableListOf() }
            val last = list.lastOrNull()
            if (last != null &&
                last.isSelf == message.isSelf &&
                last.sender == message.sender &&
                last.text == message.text &&
                kotlin.math.abs(message.timestampMs - last.timestampMs) <= DEDUPE_WINDOW_MS
            ) {
                return list.toList()
            }
            list.add(message)
            while (list.size > MAX_MESSAGES_PER_CONVERSATION) {
                list.removeAt(0)
            }
            return list.toList()
        }
    }

    private fun compositeKey(accountId: String?, conversationKey: String): String =
        "${accountId.orEmpty()}|$conversationKey"
}
