package app.gvoicewv.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import androidx.core.net.toUri
import app.gvoicewv.MainActivity
import app.gvoicewv.R
import app.gvoicewv.intent.IntentRouter
import app.gvoicewv.web.WebEngineHost
import app.gvoicewv.widget.RecentActivityStore
import app.gvoicewv.widget.WidgetUpdater

/**
 * Non-exported receiver handling notification actions (Inline Reply, Mark as Read, Dismiss,
 * and Missed-Call Callback) directly from the notification shade or Wear OS / Android Auto.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext
        val action = intent?.action ?: return
        val notifKey = intent.getStringExtra(NotificationHelper.EXTRA_NOTIF_KEY).orEmpty()
        val tag = intent.getStringExtra(NotificationHelper.EXTRA_NOTIF_TAG).orEmpty()
        val accountId = intent.getStringExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT)
        val conversationTitle = intent.getStringExtra(EXTRA_CONVERSATION_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: appContext.getString(R.string.app_name)

        when (action) {
            ACTION_INLINE_REPLY -> {
                val replyText = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_TEXT_REPLY)
                    ?.toString()
                    ?.trim()
                    .orEmpty()
                if (replyText.isEmpty()) return

                val conversationKey = tag.ifBlank { notifKey }
                val selfLabel = NotificationHelper.accountLabelFor(accountId)
                    ?: appContext.getString(R.string.notif_me_label)
                ConversationHistoryCache.recordOutgoingReply(
                    accountId = accountId,
                    conversationKey = conversationKey,
                    selfName = selfLabel,
                    text = replyText,
                )
                NotificationHelper.refreshMessageNotificationAfterReply(
                    context = appContext,
                    accountId = accountId,
                    notifKey = notifKey,
                    tag = conversationKey,
                    conversationTitle = conversationTitle,
                )
                RecentActivityStore.markItemRead(appContext, "${accountId.orEmpty()}:$conversationKey")
                WidgetUpdater.updateAll(appContext)
                WebEngineHost.replyToNotification(accountId, notifKey, replyText)
            }

            ACTION_MARK_AS_READ -> {
                val conversationKey = tag.ifBlank { notifKey }
                NotificationHelper.cancelWebNotification(appContext, conversationKey, accountId)
                ConversationHistoryCache.clear(accountId, conversationKey)
                RecentActivityStore.markItemRead(appContext, "${accountId.orEmpty()}:$conversationKey")
                WidgetUpdater.updateAll(appContext)
                WebEngineHost.markNotificationRead(accountId, notifKey)
            }

            ACTION_NOTIFICATION_DISMISSED -> {
                val conversationKey = tag.ifBlank { notifKey }
                ConversationHistoryCache.clear(accountId, conversationKey)
                WebEngineHost.closeWebNotification(accountId, notifKey)
            }

            ACTION_CALL_BACK -> {
                val phoneNumber = intent.getStringExtra(EXTRA_PHONE_NUMBER)?.trim().orEmpty()
                if (phoneNumber.isEmpty()) return
                val conversationKey = tag.ifBlank { notifKey }
                NotificationHelper.cancelWebNotification(appContext, conversationKey, accountId)
                RecentActivityStore.markItemRead(appContext, "${accountId.orEmpty()}:$conversationKey")
                WidgetUpdater.updateAll(appContext)

                val dialIntent = Intent(appContext, MainActivity::class.java).apply {
                    this.action = IntentRouter.ACTION_DIAL
                    data = "tel:$phoneNumber".toUri()
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP,
                    )
                    if (!accountId.isNullOrBlank()) {
                        putExtra(IntentRouter.EXTRA_ACCOUNT_ID, accountId)
                    }
                }
                appContext.startActivity(dialIntent)
            }
        }
    }

    companion object {
        const val ACTION_INLINE_REPLY = "app.gvoicewv.action.INLINE_REPLY"
        const val ACTION_MARK_AS_READ = "app.gvoicewv.action.MARK_AS_READ"
        const val ACTION_NOTIFICATION_DISMISSED = "app.gvoicewv.action.NOTIFICATION_DISMISSED"
        const val ACTION_CALL_BACK = "app.gvoicewv.action.CALL_BACK"
        const val KEY_TEXT_REPLY = "key_text_reply"
        const val EXTRA_CONVERSATION_TITLE = "extra_conversation_title"
        const val EXTRA_PHONE_NUMBER = "extra_phone_number"
    }
}
