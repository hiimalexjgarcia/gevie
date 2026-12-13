package app.gvoicewv.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationManagerCompat
import app.gvoicewv.R
import app.gvoicewv.account.Account

/**
 * Defines and registers the Android notification channels and per-account channel groups
 * Gevie posts to. Keeping channel creation here (separate from notification building)
 * makes the channel set easy to audit.
 */
internal object NotificationChannels {
    const val CHANNEL_MESSAGES = "gv_messages"
    const val CHANNEL_VOICEMAIL = "gv_voicemail"
    const val CHANNEL_CALLS = "gv_calls"
    const val CHANNEL_INCOMING_CALL = "gv_incoming_call"
    const val CHANNEL_INCOMING_CALL_SILENCED = "gv_incoming_call_silenced"
    const val CHANNEL_MISSED_CALL = "gv_missed_call"
    const val CHANNEL_RECONNECT = "gv_reconnect"
    const val CHANNEL_KEEP_ALIVE = "gv_keep_alive"
    const val CHANNEL_ACTIVE_CALL = "gv_active_call"

    private const val ACCOUNT_GROUP_PREFIX = "gv_group_"
    private const val ACCOUNT_CHANNEL_PREFIX = "acct_"

    private val ACCOUNT_SCOPED_BASE_CHANNELS = listOf(
        CHANNEL_MESSAGES,
        CHANNEL_VOICEMAIL,
        CHANNEL_CALLS,
        CHANNEL_INCOMING_CALL,
        CHANNEL_INCOMING_CALL_SILENCED,
        CHANNEL_MISSED_CALL,
    )

    fun groupIdFor(accountId: String): String {
        val clean = accountId.trim().ifBlank { Account.DEFAULT_ID }
        return "$ACCOUNT_GROUP_PREFIX$clean"
    }

    /**
     * Resolves the Android notification channel ID for [accountId] and [baseChannelId].
     * The default account (`null`, blank, or [Account.DEFAULT_ID]) preserves the legacy channel IDs
     * directly; additional accounts receive `acct_<accountId>_<baseChannelId>` scoped to their group.
     */
    fun accountChannelId(accountId: String?, baseChannelId: String): String {
        val clean = accountId?.trim().orEmpty()
        if (clean.isEmpty() || clean == Account.DEFAULT_ID) {
            return baseChannelId
        }
        return "$ACCOUNT_CHANNEL_PREFIX${clean}_$baseChannelId"
    }

    fun ensureChannels(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        val channels = buildAccountScopedChannels(context, groupId = null, accountId = null) + listOf(
            NotificationChannel(
                CHANNEL_RECONNECT,
                context.getString(R.string.notif_channel_reconnect),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notif_channel_reconnect_desc)
                setShowBadge(false)
            },
            NotificationChannel(
                CHANNEL_KEEP_ALIVE,
                context.getString(R.string.notif_channel_keep_alive),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notif_channel_keep_alive_desc)
                setShowBadge(false)
            },
            NotificationChannel(
                CHANNEL_ACTIVE_CALL,
                context.getString(R.string.notif_channel_active_call),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notif_channel_active_call_desc)
                setShowBadge(false)
            },
        )
        manager.createNotificationChannels(channels)
    }

    /**
     * Creates/updates a [NotificationChannelGroup] and dedicated alert channels per account so
     * users can customize ringtones, vibration, and DND overrides independently per Gevie
     * account in Android Settings, and prunes groups/channels for removed accounts.
     */
    fun syncAccountChannelGroups(context: Context, accounts: List<Account>) {
        val effectiveAccounts = accounts.ifEmpty { listOf(Account.DEFAULT_ACCOUNT) }
        val manager = NotificationManagerCompat.from(context)
        ensureChannels(context)

        val validGroupIds = LinkedHashSet<String>(effectiveAccounts.size)
        val validExtraChannelIds = LinkedHashSet<String>()

        for (account in effectiveAccounts) {
            val groupId = groupIdFor(account.id)
            validGroupIds.add(groupId)
            manager.createNotificationChannelGroup(
                NotificationChannelGroup(groupId, account.label),
            )
            val scopedChannels = buildAccountScopedChannels(
                context = context,
                groupId = groupId,
                accountId = account.id,
            )
            if (account.id != Account.DEFAULT_ID) {
                scopedChannels.forEach { validExtraChannelIds.add(it.id) }
            }
            manager.createNotificationChannels(scopedChannels)
        }

        val existingChannels = runCatching { manager.notificationChannels }.getOrDefault(emptyList())
        for (channel in existingChannels) {
            val id = channel.id
            if (id.startsWith(ACCOUNT_CHANNEL_PREFIX) && id !in validExtraChannelIds) {
                runCatching { manager.deleteNotificationChannel(id) }
            }
        }

        val existingGroups = runCatching { manager.notificationChannelGroups }.getOrDefault(emptyList())
        for (group in existingGroups) {
            val id = group.id
            if (id.startsWith(ACCOUNT_GROUP_PREFIX) && id !in validGroupIds) {
                runCatching { manager.deleteNotificationChannelGroup(id) }
            }
        }
    }

    private fun buildAccountScopedChannels(
        context: Context,
        groupId: String?,
        accountId: String?,
    ): List<NotificationChannel> =
        ACCOUNT_SCOPED_BASE_CHANNELS.map { baseId ->
            val resolvedId = accountChannelId(accountId, baseId)
            when (baseId) {
                CHANNEL_MESSAGES -> NotificationChannel(
                    resolvedId,
                    context.getString(R.string.notif_channel_messages),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.notif_channel_messages_desc)
                    if (groupId != null) group = groupId
                }

                CHANNEL_VOICEMAIL -> NotificationChannel(
                    resolvedId,
                    context.getString(R.string.notif_channel_voicemail),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.notif_channel_voicemail_desc)
                    if (groupId != null) group = groupId
                }

                CHANNEL_CALLS -> NotificationChannel(
                    resolvedId,
                    context.getString(R.string.notif_channel_calls),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.notif_channel_calls_desc)
                    if (groupId != null) group = groupId
                }

                CHANNEL_INCOMING_CALL -> NotificationChannel(
                    resolvedId,
                    context.getString(R.string.notif_channel_incoming_call),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.notif_channel_incoming_call_desc)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0L, 1000L, 1000L)
                    val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    if (ringtoneUri != null) {
                        setSound(
                            ringtoneUri,
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build(),
                        )
                    }
                    if (groupId != null) group = groupId
                }

                CHANNEL_INCOMING_CALL_SILENCED -> NotificationChannel(
                    resolvedId,
                    context.getString(R.string.notif_channel_incoming_call_silenced),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.notif_channel_incoming_call_silenced_desc)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setSound(null, null)
                    enableVibration(false)
                    if (groupId != null) group = groupId
                }

                CHANNEL_MISSED_CALL -> NotificationChannel(
                    resolvedId,
                    context.getString(R.string.notif_channel_missed_call),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.notif_channel_missed_call_desc)
                    if (groupId != null) group = groupId
                }

                else -> error("Unexpected base channel $baseId")
            }
        }
}
