package app.gvoicewv.notification

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.gvoicewv.MainActivity
import app.gvoicewv.R
import app.gvoicewv.call.CallSessionCoordinator
import app.gvoicewv.call.CallUiState

/**
 * Registers notification channels and builds/displays Android notifications for
 * Google Voice messages, voicemails, calls, incoming ringing calls, and the optional keep-alive service.
 */
object NotificationHelper {
    const val ACTION_OPEN_NOTIFICATION = "app.gvoicewv.action.OPEN_NOTIFICATION"
    const val ACTION_INCOMING_CALL_FULL_SCREEN = "app.gvoicewv.action.INCOMING_CALL_FULL_SCREEN"
    const val ACTION_ANSWER_INCOMING_CALL = "app.gvoicewv.action.ANSWER_INCOMING_CALL"
    const val ACTION_DECLINE_INCOMING_CALL = "app.gvoicewv.action.DECLINE_INCOMING_CALL"
    const val EXTRA_NOTIF_KEY = "notif_key"
    const val EXTRA_NOTIF_TAG = "notif_tag"
    const val EXTRA_NOTIF_CATEGORY = "notif_category"
    const val EXTRA_NOTIF_ACCOUNT = "notif_account"

    const val KEEP_ALIVE_NOTIFICATION_ID = 1001
    const val ACTIVE_CALL_NOTIFICATION_ID = 1002
    const val INCOMING_CALL_NOTIFICATION_ID = 1003
    const val WEB_NOTIFICATION_ID = 2001

    internal const val BRAND_COLOR = 0xFF7C3AED.toInt()
    internal const val NOTIFICATION_GROUP_PREFIX = "gv:acct:"

    /** Registers the notification channels defined in [NotificationChannels]. */
    fun ensureChannels(context: Context) {
        NotificationChannels.ensureChannels(context)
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
     * several Google Voice accounts stay distinguishable and bundle cleanly. [accountId] and
     * [decline] are used to route an incoming-call notification to the right account's engine.
     */
    fun showWebNotification(
        context: Context,
        action: BridgeIncomingAction.ShowNotification,
        accountLabel: String? = null,
        accountId: String? = null,
        decline: () -> Unit = {},
    ) {
        if (action.category == NotificationCategory.CALLS && action.requireInteraction) {
            CallSessionCoordinator.onIncomingCallStarted(
                context = context,
                accountId = accountId.orEmpty(),
                accountLabel = accountLabel,
                callerTitle = action.title,
                callerSubtitle = action.body,
                webNotifTag = action.tag,
                decline = decline,
            )
            return
        }
        ensureChannels(context)
        postIfPermitted(
            context = context,
            id = WEB_NOTIFICATION_ID,
            tag = NotificationTags.resolve(accountId, action.tag),
        ) {
            val channelId = when (action.category) {
                NotificationCategory.MESSAGES -> NotificationChannels.CHANNEL_MESSAGES
                NotificationCategory.VOICEMAIL -> NotificationChannels.CHANNEL_VOICEMAIL
                NotificationCategory.CALLS -> NotificationChannels.CHANNEL_CALLS
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                this.action = ACTION_OPEN_NOTIFICATION
                data = "gvoicewv://notif/${Uri.encode(action.tag)}".toUri()
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(EXTRA_NOTIF_KEY, action.notifKey)
                putExtra(EXTRA_NOTIF_TAG, action.tag)
                putExtra(EXTRA_NOTIF_CATEGORY, action.category.name)
                if (!accountId.isNullOrBlank()) putExtra(EXTRA_NOTIF_ACCOUNT, accountId)
            }

            val contentIntent = PendingIntent.getActivity(
                context,
                action.tag.hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_gv_notification)
                .setColor(BRAND_COLOR)
                .setContentTitle(action.title)
                .setContentText(action.body)
                .setAutoCancel(true)
                .setOngoing(action.requireInteraction)
                .setPriority(
                    if (action.category == NotificationCategory.VOICEMAIL) {
                        NotificationCompat.PRIORITY_DEFAULT
                    } else {
                        NotificationCompat.PRIORITY_HIGH
                    },
                )
                .setCategory(
                    if (action.category == NotificationCategory.CALLS) {
                        NotificationCompat.CATEGORY_CALL
                    } else {
                        NotificationCompat.CATEGORY_MESSAGE
                    },
                )
                .setContentIntent(contentIntent)

            applyAccountGroup(builder, accountLabel)

            if (action.body.isNotBlank()) {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(action.body))
            }

            builder.build()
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
    ) {
        ensureChannels(context)
        postIfPermitted(context = context, id = INCOMING_CALL_NOTIFICATION_ID) {
            buildIncomingCallNotification(context, callerTitle, callerSubtitle, accountLabel)
        }
    }

    fun buildIncomingCallNotification(
        context: Context,
        callerTitle: String,
        callerSubtitle: String,
        accountLabel: String? = null,
    ): Notification = NotificationBuilders.buildIncomingCallNotification(
        context = context,
        callerTitle = callerTitle,
        callerSubtitle = callerSubtitle,
        accountLabel = accountLabel,
    )

    fun cancelIncomingCallNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(INCOMING_CALL_NOTIFICATION_ID)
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
