package app.gvoicewv.widget

import android.content.Context
import app.gvoicewv.account.Account
import app.gvoicewv.notification.NotificationCategory

/**
 * SharedPreferences-backed store retaining up to 5 recent Gevie alerts and unread counts
 * for home-screen widgets without needing background network polling.
 */
internal object RecentActivityStore {
    private const val PREFS_NAME = "gvoice_recent_widget_activity"
    private const val KEY_ITEMS = "items"
    private const val KEY_ACTIVE_ACCOUNT_ID = "active_account_id"
    private const val KEY_ACTIVE_ACCOUNT_LABEL = "active_account_label"

    private val lock = Any()

    fun setActiveAccount(context: Context, accountId: String, accountLabel: String) {
        synchronized(lock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_ACTIVE_ACCOUNT_ID, accountId.ifBlank { Account.DEFAULT_ID })
                .putString(KEY_ACTIVE_ACCOUNT_LABEL, accountLabel.ifBlank { "Account 1" })
                .apply()
        }
    }

    fun activeAccount(context: Context): Pair<String, String> =
        synchronized(lock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val id = prefs.getString(KEY_ACTIVE_ACCOUNT_ID, null)?.takeIf { it.isNotBlank() }
                ?: Account.DEFAULT_ID
            val label = prefs.getString(KEY_ACTIVE_ACCOUNT_LABEL, null)?.takeIf { it.isNotBlank() }
                ?: "Account 1"
            id to label
        }

    fun record(
        context: Context,
        id: String,
        accountId: String?,
        accountLabel: String?,
        category: NotificationCategory,
        title: String,
        snippet: String,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val cleanAccountId = accountId?.trim().takeUnless { it.isNullOrEmpty() } ?: Account.DEFAULT_ID
        val cleanLabel = accountLabel?.trim().takeUnless { it.isNullOrEmpty() } ?: "Account 1"
        val item = RecentActivityItem(
            id = id.ifBlank { "$cleanAccountId:${category.name}:$timestampMs" },
            accountId = cleanAccountId,
            accountLabel = cleanLabel,
            category = category,
            title = title,
            snippet = snippet,
            timestampMs = timestampMs,
            unread = true,
        )
        synchronized(lock) {
            val current = readItemsLocked(context)
            val updated = RecentActivityCodec.record(current, item)
            writeItemsLocked(context, updated)
        }
    }

    fun markCategoryRead(
        context: Context,
        category: NotificationCategory,
        accountId: String? = null,
    ) {
        synchronized(lock) {
            val current = readItemsLocked(context)
            val updated = RecentActivityCodec.markCategoryRead(current, category, accountId)
            writeItemsLocked(context, updated)
        }
    }

    fun markItemRead(context: Context, itemId: String) {
        synchronized(lock) {
            val current = readItemsLocked(context)
            val updated = RecentActivityCodec.markItemRead(current, itemId)
            writeItemsLocked(context, updated)
        }
    }

    fun markAllRead(context: Context) {
        synchronized(lock) {
            val current = readItemsLocked(context)
            val updated = RecentActivityCodec.markAllRead(current)
            writeItemsLocked(context, updated)
        }
    }

    fun snapshot(context: Context): RecentActivitySnapshot =
        synchronized(lock) {
            RecentActivityCodec.snapshot(readItemsLocked(context))
        }

    private fun readItemsLocked(context: Context): List<RecentActivityItem> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return RecentActivityCodec.decode(prefs.getString(KEY_ITEMS, null))
    }

    private fun writeItemsLocked(context: Context, items: List<RecentActivityItem>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ITEMS, RecentActivityCodec.encode(items)).apply()
    }
}
