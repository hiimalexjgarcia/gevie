package app.gvoicewv.widget

import app.gvoicewv.notification.NotificationCategory

data class RecentActivityItem(
    val id: String,
    val accountId: String,
    val accountLabel: String,
    val category: NotificationCategory,
    val title: String,
    val snippet: String,
    val timestampMs: Long,
    val unread: Boolean,
)

data class RecentActivitySnapshot(
    val items: List<RecentActivityItem> = emptyList(),
    val unreadMessages: Int = 0,
    val unreadCalls: Int = 0,
    val unreadVoicemails: Int = 0,
) {
    val totalUnread: Int
        get() = unreadMessages + unreadCalls + unreadVoicemails
}

/**
 * Pure-Kotlin line-based serializer and aggregator for recent activity entries shown in home
 * screen widgets, avoiding `org.json.JSONObject` so unit tests run directly on the JVM.
 */
internal object RecentActivityCodec {
    private const val MAX_ITEMS = 5
    private const val RECORD_SEPARATOR = "\n"
    private const val FIELD_SEPARATOR = "\u001F"

    fun encode(items: List<RecentActivityItem>): String =
        items.take(MAX_ITEMS).joinToString(RECORD_SEPARATOR) { item ->
            listOf(
                sanitizeField(item.id),
                sanitizeField(item.accountId),
                sanitizeField(item.accountLabel),
                item.category.name,
                sanitizeField(item.title),
                sanitizeField(item.snippet),
                item.timestampMs.toString(),
                if (item.unread) "1" else "0",
            ).joinToString(FIELD_SEPARATOR)
        }

    fun decode(raw: String?): List<RecentActivityItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split(FIELD_SEPARATOR)
                if (parts.size < 8) return@mapNotNull null
                val category = enumValues<NotificationCategory>().firstOrNull { it.name == parts[3] }
                    ?: return@mapNotNull null
                val timestamp = parts[6].toLongOrNull() ?: return@mapNotNull null
                val unread = parts[7] == "1"
                RecentActivityItem(
                    id = parts[0],
                    accountId = parts[1],
                    accountLabel = parts[2],
                    category = category,
                    title = parts[4],
                    snippet = parts[5],
                    timestampMs = timestamp,
                    unread = unread,
                )
            }
            .take(MAX_ITEMS)
            .toList()
    }

    fun record(
        existing: List<RecentActivityItem>,
        newItem: RecentActivityItem,
    ): List<RecentActivityItem> {
        val filtered = existing.filterNot { it.id == newItem.id }
        return (listOf(newItem) + filtered).take(MAX_ITEMS)
    }

    fun markCategoryRead(
        existing: List<RecentActivityItem>,
        category: NotificationCategory,
        accountId: String? = null,
    ): List<RecentActivityItem> =
        existing.map { item ->
            val matchesAccount = accountId == null || item.accountId == accountId
            if (item.category == category && matchesAccount) {
                item.copy(unread = false)
            } else {
                item
            }
        }

    fun markItemRead(existing: List<RecentActivityItem>, itemId: String): List<RecentActivityItem> =
        existing.map { item ->
            if (item.id == itemId) item.copy(unread = false) else item
        }

    fun markAllRead(existing: List<RecentActivityItem>): List<RecentActivityItem> =
        existing.map { it.copy(unread = false) }

    fun snapshot(items: List<RecentActivityItem>): RecentActivitySnapshot =
        RecentActivitySnapshot(
            items = items.take(MAX_ITEMS),
            unreadMessages = items.count { it.unread && it.category == NotificationCategory.MESSAGES },
            unreadCalls = items.count { it.unread && it.category == NotificationCategory.CALLS },
            unreadVoicemails = items.count { it.unread && it.category == NotificationCategory.VOICEMAIL },
        )

    private fun sanitizeField(raw: String): String =
        raw.replace(FIELD_SEPARATOR, " ")
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
            .take(200)
}
