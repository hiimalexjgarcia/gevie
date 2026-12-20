package app.gvoicewv.notification

import android.Manifest
import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.gvoicewv.account.Account
import app.gvoicewv.call.CallSessionCoordinator
import app.gvoicewv.call.CallUiState
import app.gvoicewv.contacts.ContactLookupHelper
import app.gvoicewv.intent.ConversationShortcutManager
import app.gvoicewv.widget.RecentActivityStore
import app.gvoicewv.widget.WidgetUpdater
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Registers notification channels and builds/displays Android notifications for
 * Gevie messages (`MessagingStyle` + inline reply + bubbles), voicemails, missed calls
 * (with callback action), incoming ringing calls, reconnect prompts, and foreground services.
 */
object NotificationHelper {
    const val ACTION_OPEN_NOTIFICATION = "app.gvoicewv.action.OPEN_NOTIFICATION"
    const val ACTION_INCOMING_CALL_FULL_SCREEN = "app.gvoicewv.action.INCOMING_CALL_FULL_SCREEN"
    const val ACTION_ANSWER_INCOMING_CALL = "app.gvoicewv.action.ANSWER_INCOMING_CALL"
    const val ACTION_DECLINE_INCOMING_CALL = "app.gvoicewv.action.DECLINE_INCOMING_CALL"
    const val ACTION_SILENCE_INCOMING_CALL = "app.gvoicewv.action.SILENCE_INCOMING_CALL"
    const val EXTRA_NOTIF_KEY = "notif_key"
    const val EXTRA_NOTIF_TAG = "notif_tag"
    const val EXTRA_NOTIF_CATEGORY = "notif_category"
    const val EXTRA_NOTIF_ACCOUNT = "notif_account"

    const val KEEP_ALIVE_NOTIFICATION_ID = 1001
    const val ACTIVE_CALL_NOTIFICATION_ID = 1002
    const val INCOMING_CALL_NOTIFICATION_ID = 1003
    const val RECONNECT_NOTIFICATION_ID = 1004
    const val WEB_NOTIFICATION_ID = 2001

    internal const val BRAND_COLOR = 0xFF7C3AED.toInt()
    internal const val NOTIFICATION_GROUP_PREFIX = "gv:acct:"

    private val notifExecutor = Executors.newSingleThreadExecutor()
    private val accountNotificationsEnabled = ConcurrentHashMap<String, Boolean>()
    private val accountLabels = ConcurrentHashMap<String, String>()

    @Volatile
    private var contactEnrichmentEnabled: Boolean = false

    @Volatile
    private var bubblesEnabled: Boolean = true

    /** Registers the notification channels defined in [NotificationChannels]. */
    fun ensureChannels(context: Context) {
        NotificationChannels.ensureChannels(context)
    }

    fun syncAccountChannelGroups(context: Context, accounts: List<Account>) {
        updateAccountPreferences(accounts)
        NotificationChannels.syncAccountChannelGroups(context, accounts)
    }

    fun updateAccountPreferences(accounts: List<Account>) {
        val validIds = HashSet<String>(accounts.size)
        for (account in accounts) {
            validIds.add(account.id)
            accountNotificationsEnabled[account.id] = account.notificationsEnabled
            accountLabels[account.id] = account.label
        }
        accountNotificationsEnabled.keys.retainAll(validIds)
        accountLabels.keys.retainAll(validIds)
    }

    fun setFeatureFlags(contactEnrichment: Boolean, bubbles: Boolean) {
        contactEnrichmentEnabled = contactEnrichment
        bubblesEnabled = bubbles
    }

    internal fun accountLabelFor(accountId: String?): String? {
        val clean = accountId?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        return accountLabels[clean]
    }

    fun isAccountNotificationsEnabled(accountId: String?): Boolean {
        val clean = accountId?.trim().takeUnless { it.isNullOrEmpty() } ?: return true
        return accountNotificationsEnabled[clean] ?: true
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun jsPermissionState(context: Context): String {
        val systemEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return if (systemEnabled) "default" else "denied"
        }
        return if (systemEnabled) "granted" else "denied"
    }

    /**
     * Posts a message/voicemail/call notification. When [accountLabel] is provided the
     * notification is grouped per account and labelled with the account, so notifications from
     * several accounts stay distinguishable and bundle cleanly.
     */
    fun showWebNotification(
        context: Context,
        action: BridgeIncomingAction.ShowNotification,
        accountLabel: String? = null,
        accountId: String? = null,
        decline: () -> Unit = {},
    ) {
        if (!isAccountNotificationsEnabled(accountId)) {
            if (action.category == NotificationCategory.CALLS && action.requireInteraction) {
                decline()
            }
            return
        }

        val appContext = context.applicationContext
        val effectiveLabel = accountLabelFor(accountId)
            ?: accountLabel?.trim()?.takeIf { it.isNotEmpty() }

        if (action.category == NotificationCategory.CALLS && action.requireInteraction) {
            CallSessionCoordinator.onIncomingCallStarted(
                context = appContext,
                accountId = accountId.orEmpty(),
                accountLabel = effectiveLabel,
                callerTitle = action.title,
                callerSubtitle = action.body,
                webNotifTag = action.tag,
                decline = decline,
            )
            return
        }

        ensureChannels(appContext)
        val resolveContacts = contactEnrichmentEnabled
        val allowBubbles = bubblesEnabled

        notifExecutor.execute {
            val contact = ContactLookupHelper.lookup(
                context = appContext,
                enabled = resolveContacts,
                title = action.title,
                body = action.body,
            )
            val resolvedTitle = contact?.displayName?.takeIf { it.isNotBlank() } ?: action.title
            val resolvedPhone = contact?.phoneNumber ?: action.phoneNumber
            val effectiveTag = if (action.category == NotificationCategory.MESSAGES) {
                NotificationTags.messageConversationTag(
                    rawTitle = action.title,
                    resolvedTitle = resolvedTitle,
                    phoneNumber = resolvedPhone,
                    fallbackTag = action.tag,
                )
            } else {
                action.tag
            }

            RecentActivityStore.record(
                context = appContext,
                id = "${accountId.orEmpty()}:$effectiveTag",
                accountId = accountId,
                accountLabel = effectiveLabel,
                category = action.category,
                title = resolvedTitle,
                snippet = action.body,
            )
            WidgetUpdater.updateAll(appContext)

            val baseChannel = when {
                action.category == NotificationCategory.MESSAGES -> NotificationChannels.CHANNEL_MESSAGES
                action.category == NotificationCategory.VOICEMAIL -> NotificationChannels.CHANNEL_VOICEMAIL
                action.isMissedCall -> NotificationChannels.CHANNEL_MISSED_CALL
                else -> NotificationChannels.CHANNEL_CALLS
            }
            val channelId = NotificationChannels.accountChannelId(accountId, baseChannel)

            postIfPermitted(
                context = appContext,
                id = WEB_NOTIFICATION_ID,
                tag = NotificationTags.resolve(accountId, effectiveTag),
            ) {
                if (action.category == NotificationCategory.MESSAGES) {
                    val webAvatars = if (contact?.adaptiveIcon == null) {
                        NotificationAvatarFactory.fetchWebAvatarIcons(action.iconUrl, accountId)
                    } else {
                        null
                    }
                    val senderIcon = contact?.icon ?: webAvatars?.circular
                    val adaptiveBubbleIcon = contact?.adaptiveIcon
                        ?: webAvatars?.adaptive
                        ?: NotificationAvatarFactory.createAdaptiveFallbackIcon(appContext, resolvedTitle)
                    BubbleConversationStore.registerWebTag(accountId, action.tag, effectiveTag)
                    BubbleConversationStore.recordMetadata(
                        accountId = accountId,
                        tag = effectiveTag,
                        rawTitle = action.title,
                        displayName = resolvedTitle,
                        phoneNumber = resolvedPhone,
                        messageSnippet = action.body,
                        senderIcon = senderIcon,
                        adaptiveIcon = adaptiveBubbleIcon,
                    )
                    val history = ConversationHistoryCache.recordIncoming(
                        accountId = accountId,
                        conversationKey = effectiveTag,
                        sender = resolvedTitle,
                        text = action.body.ifBlank { resolvedTitle },
                    )
                    val shortcutId = ConversationShortcutManager.pushConversationShortcut(
                        context = appContext,
                        accountId = accountId,
                        conversationKey = effectiveTag,
                        notifKey = action.notifKey,
                        displayName = resolvedTitle,
                        personIcon = adaptiveBubbleIcon,
                    )
                    NotificationBuilders.buildMessageNotification(
                        context = appContext,
                        channelId = channelId,
                        notifKey = action.notifKey,
                        tag = effectiveTag,
                        accountId = accountId,
                        accountLabel = effectiveLabel,
                        senderName = resolvedTitle,
                        senderIcon = senderIcon,
                        messages = history,
                        shortcutId = shortcutId,
                        bubblesEnabled = allowBubbles,
                        bubbleIcon = adaptiveBubbleIcon,
                        rawSenderTitle = action.title,
                        phoneNumber = resolvedPhone,
                        messageSnippet = action.body,
                        conversationUrl = BubbleConversationStore.getUrlForTag(accountId, effectiveTag),
                    )
                } else {
                    NotificationBuilders.buildAlertNotification(
                        context = appContext,
                        channelId = channelId,
                        action = action,
                        accountId = accountId,
                        accountLabel = effectiveLabel,
                        resolvedTitle = resolvedTitle,
                        resolvedPhoneNumber = resolvedPhone,
                    )
                }
            }
        }
    }

    internal fun refreshMessageNotificationAfterReply(
        context: Context,
        accountId: String?,
        notifKey: String,
        tag: String,
        conversationTitle: String,
    ) {
        val appContext = context.applicationContext
        val history = ConversationHistoryCache.messagesFor(accountId, tag)
        if (history.isEmpty()) {
            cancelWebNotification(appContext, tag, accountId)
            return
        }
        val channelId = NotificationChannels.accountChannelId(accountId, NotificationChannels.CHANNEL_MESSAGES)
        val shortcutId = ConversationShortcutManager.conversationShortcutId(accountId, tag)
        val label = accountLabelFor(accountId)
        val cached = BubbleConversationStore.get(accountId, tag)
        val fallbackBubbleIcon = cached?.adaptiveIcon
            ?: NotificationAvatarFactory.createAdaptiveFallbackIcon(appContext, conversationTitle)
        postIfPermitted(
            context = appContext,
            id = WEB_NOTIFICATION_ID,
            tag = NotificationTags.resolve(accountId, tag),
        ) {
            NotificationBuilders.buildMessageNotification(
                context = appContext,
                channelId = channelId,
                notifKey = notifKey,
                tag = tag,
                accountId = accountId,
                accountLabel = label,
                senderName = conversationTitle,
                senderIcon = cached?.senderIcon,
                messages = history,
                shortcutId = shortcutId,
                bubblesEnabled = bubblesEnabled,
                onlyAlertOnce = true,
                bubbleIcon = fallbackBubbleIcon,
                rawSenderTitle = cached?.rawTitle ?: conversationTitle,
                phoneNumber = cached?.phoneNumber,
                messageSnippet = cached?.messageSnippet.orEmpty(),
                conversationUrl = cached?.conversationUrl,
            )
        }
    }

    internal fun applyAccountGroup(builder: NotificationCompat.Builder, accountLabel: String?) {
        val cleanLabel = accountLabel?.trim().orEmpty()
        if (cleanLabel.isNotEmpty()) {
            builder.setSubText(cleanLabel).setGroup(NOTIFICATION_GROUP_PREFIX + cleanLabel)
        }
    }

    fun cancelWebNotification(context: Context, tag: String?, accountId: String? = null) {
        if (!tag.isNullOrBlank()) {
            BubbleConversationStore.clearActiveWebTags(accountId, tag)
            NotificationManagerCompat.from(context).cancel(
                NotificationTags.resolve(accountId, tag),
                WEB_NOTIFICATION_ID,
            )
        }
    }

    /**
     * Posts a high-priority, persistent ringing incoming call notification with Answer,
     * Decline, and lock-screen full-screen wake support.
     */
    fun showIncomingCallNotification(
        context: Context,
        callerTitle: String,
        callerSubtitle: String,
        accountLabel: String? = null,
        silenced: Boolean = false,
        accountId: String? = null,
    ) {
        val appContext = context.applicationContext
        ensureChannels(appContext)
        val baseChannel = if (silenced) {
            NotificationChannels.CHANNEL_INCOMING_CALL_SILENCED
        } else {
            NotificationChannels.CHANNEL_INCOMING_CALL
        }
        val channelId = NotificationChannels.accountChannelId(accountId, baseChannel)
        val resolveContacts = contactEnrichmentEnabled

        if (resolveContacts && ContactLookupHelper.hasReadContactsPermission(appContext)) {
            notifExecutor.execute {
                val contact = ContactLookupHelper.lookup(
                    context = appContext,
                    enabled = true,
                    title = callerTitle,
                    body = callerSubtitle,
                )
                val resolvedTitle = contact?.displayName?.takeIf { it.isNotBlank() } ?: callerTitle
                postIfPermitted(context = appContext, id = INCOMING_CALL_NOTIFICATION_ID) {
                    NotificationBuilders.buildIncomingCallNotification(
                        context = appContext,
                        callerTitle = resolvedTitle,
                        callerSubtitle = callerSubtitle,
                        accountLabel = accountLabel,
                        silenced = silenced,
                        channelIdOverride = channelId,
                        callerIcon = contact?.icon,
                    )
                }
            }
        } else {
            postIfPermitted(context = appContext, id = INCOMING_CALL_NOTIFICATION_ID) {
                NotificationBuilders.buildIncomingCallNotification(
                    context = appContext,
                    callerTitle = callerTitle,
                    callerSubtitle = callerSubtitle,
                    accountLabel = accountLabel,
                    silenced = silenced,
                    channelIdOverride = channelId,
                )
            }
        }
    }

    fun buildIncomingCallNotification(
        context: Context,
        callerTitle: String,
        callerSubtitle: String,
        accountLabel: String? = null,
        silenced: Boolean = false,
    ): Notification = NotificationBuilders.buildIncomingCallNotification(
        context = context,
        callerTitle = callerTitle,
        callerSubtitle = callerSubtitle,
        accountLabel = accountLabel,
        silenced = silenced,
    )

    fun cancelIncomingCallNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(INCOMING_CALL_NOTIFICATION_ID)
    }

    fun showReconnectNotification(context: Context) {
        ensureChannels(context)
        postIfPermitted(context = context, id = RECONNECT_NOTIFICATION_ID) {
            NotificationBuilders.buildReconnectNotification(context)
        }
    }

    fun cancelReconnectNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(RECONNECT_NOTIFICATION_ID)
    }

    fun buildKeepAliveNotification(context: Context): Notification =
        NotificationBuilders.buildKeepAliveNotification(context)

    fun buildActiveCallNotification(context: Context, callState: CallUiState): Notification =
        NotificationBuilders.buildActiveCallNotification(context, callState)

    fun updateActiveCallNotification(context: Context, callState: CallUiState) {
        if (!callState.isCallActive) return
        runCatching {
            postIfPermitted(context = context, id = ACTIVE_CALL_NOTIFICATION_ID) {
                buildActiveCallNotification(context, callState)
            }
        }
    }

    private fun postIfPermitted(
        context: Context,
        id: Int,
        tag: String? = null,
        buildNotification: () -> Notification,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val notification = buildNotification()
        if (tag != null) {
            manager.notify(tag, id, notification)
        } else {
            manager.notify(id, notification)
        }
    }
}
