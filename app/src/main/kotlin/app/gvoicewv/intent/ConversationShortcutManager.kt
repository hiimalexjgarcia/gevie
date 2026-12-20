package app.gvoicewv.intent

import android.content.Context
import android.content.Intent
import androidx.core.app.Person
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.gvoicewv.MainActivity
import app.gvoicewv.R
import app.gvoicewv.account.Account
import app.gvoicewv.notification.NotificationAvatarFactory
import app.gvoicewv.notification.NotificationCategory
import app.gvoicewv.notification.NotificationHelper

/**
 * Manages dynamic Android shortcuts (account switcher shortcuts + long-lived conversation
 * shortcuts with [LocusIdCompat] and Direct Share categories for Conversations shade and
 * Android Sharesheet integration).
 */
internal object ConversationShortcutManager {

    const val SHARE_TARGET_CATEGORY = "app.gvoicewv.category.TEXT_SHARE_TARGET"
    private const val ACCOUNT_SHORTCUT_PREFIX = "shortcut_acct_"
    private const val CONVERSATION_SHORTCUT_PREFIX = "shortcut_conv_"
    private const val MAX_CONVERSATION_SHORTCUTS = 8

    fun accountShortcutId(accountId: String): String =
        "$ACCOUNT_SHORTCUT_PREFIX${accountId.trim().ifBlank { Account.DEFAULT_ID }}"

    fun conversationShortcutId(accountId: String?, conversationKey: String): String {
        val acct = accountId?.trim().takeUnless { it.isNullOrEmpty() } ?: Account.DEFAULT_ID
        val hash = Integer.toHexString(conversationKey.hashCode())
        return "$CONVERSATION_SHORTCUT_PREFIX${acct}_$hash"
    }

    /**
     * Publishes dynamic account-switching shortcuts when multiple accounts are configured and
     * prunes shortcuts belonging to removed accounts. Static manifest shortcuts stay untouched.
     */
    fun syncAccountShortcuts(context: Context, accounts: List<Account>) {
        val appContext = context.applicationContext
        val maxDynamic = ShortcutManagerCompat.getMaxShortcutCountPerActivity(appContext)
            .coerceAtLeast(1)
        val existingDynamic = runCatching {
            ShortcutManagerCompat.getDynamicShortcuts(appContext)
        }.getOrDefault(emptyList())

        val validAccountShortcutIds = if (accounts.size > 1) {
            accounts.map { accountShortcutId(it.id) }.toSet()
        } else {
            emptySet()
        }

        val staleAccountIds = existingDynamic
            .map { it.id }
            .filter { it.startsWith(ACCOUNT_SHORTCUT_PREFIX) && it !in validAccountShortcutIds }
        if (staleAccountIds.isNotEmpty()) {
            runCatching { ShortcutManagerCompat.removeDynamicShortcuts(appContext, staleAccountIds) }
        }

        if (accounts.size <= 1) return

        val icon = IconCompat.createWithResource(appContext, R.drawable.ic_shortcut_messages)
        val accountShortcuts = accounts.take((maxDynamic - 2).coerceAtLeast(1)).mapIndexed { idx, acct ->
            val intent = Intent(appContext, MainActivity::class.java).apply {
                action = IntentRouter.ACTION_SHORTCUT_MESSAGES
                putExtra(IntentRouter.EXTRA_ACCOUNT_ID, acct.id)
            }
            ShortcutInfoCompat.Builder(appContext, accountShortcutId(acct.id))
                .setShortLabel(acct.label)
                .setLongLabel(appContext.getString(R.string.shortcut_account_long, acct.label))
                .setIcon(icon)
                .setRank(idx)
                .setIntent(intent)
                .build()
        }

        runCatching {
            accountShortcuts.forEach { shortcut ->
                ShortcutManagerCompat.pushDynamicShortcut(appContext, shortcut)
            }
        }
    }

    /**
     * Publishes or updates a long-lived conversation shortcut for [conversationKey] so message
     * notifications integrate with Android's Conversations section, chat bubbles, and Direct Share.
     */
    fun pushConversationShortcut(
        context: Context,
        accountId: String?,
        conversationKey: String,
        notifKey: String,
        displayName: String,
        personIcon: IconCompat? = null,
    ): String {
        val appContext = context.applicationContext
        val shortcutId = conversationShortcutId(accountId, conversationKey)
        val cleanName = displayName.trim().ifBlank { "Gevie" }
        val cleanAccountId = accountId?.trim().takeUnless { it.isNullOrEmpty() } ?: Account.DEFAULT_ID

        val icon = personIcon ?: NotificationAvatarFactory.createAdaptiveFallbackIcon(appContext, cleanName)
        val person = Person.Builder()
            .setName(cleanName)
            .setIcon(icon)
            .setImportant(true)
            .build()

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            action = NotificationHelper.ACTION_OPEN_NOTIFICATION
            putExtra(NotificationHelper.EXTRA_NOTIF_KEY, notifKey)
            putExtra(NotificationHelper.EXTRA_NOTIF_TAG, conversationKey)
            putExtra(NotificationHelper.EXTRA_NOTIF_CATEGORY, NotificationCategory.MESSAGES.name)
            putExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT, cleanAccountId)
        }

        val shortcut = ShortcutInfoCompat.Builder(appContext, shortcutId)
            .setShortLabel(cleanName)
            .setLongLabel(cleanName)
            .setPerson(person)
            .setIcon(icon)
            .setLongLived(true)
            .setLocusId(LocusIdCompat(shortcutId))
            .setCategories(setOf(SHARE_TARGET_CATEGORY))
            .setIntent(launchIntent)
            .build()

        runCatching {
            pruneOldConversationShortcuts(appContext, keepId = shortcutId)
            ShortcutManagerCompat.pushDynamicShortcut(appContext, shortcut)
        }
        return shortcutId
    }

    private fun pruneOldConversationShortcuts(context: Context, keepId: String) {
        val allDynamic = ShortcutManagerCompat.getDynamicShortcuts(context)
        val maxTotal = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtLeast(1)
        val otherDynamic = allDynamic.count { !it.id.startsWith(CONVERSATION_SHORTCUT_PREFIX) }
        val availableForConv = (maxTotal - otherDynamic - 3).coerceAtLeast(1)
        val limit = minOf(MAX_CONVERSATION_SHORTCUTS, availableForConv)
        val convShortcuts = allDynamic
            .filter { it.id.startsWith(CONVERSATION_SHORTCUT_PREFIX) && it.id != keepId }
        if (convShortcuts.size >= limit) {
            val overflow = convShortcuts
                .sortedBy { it.lastChangedTimestamp }
                .take(convShortcuts.size - limit + 1)
                .map { it.id }
            if (overflow.isNotEmpty()) {
                ShortcutManagerCompat.removeDynamicShortcuts(context, overflow)
            }
        }
    }
}
