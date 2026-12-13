package app.gvoicewv.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import app.gvoicewv.MainActivity
import app.gvoicewv.R
import app.gvoicewv.intent.IntentRouter
import app.gvoicewv.notification.NotificationCategory

/**
 * Resizable home-screen widget displaying the active account, unread tab counts,
 * a compose button, and up to 3 recent notification alerts stored locally.
 */
class RecentActivityWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val snapshot = RecentActivityStore.snapshot(context)
        val (activeId, activeLabel) = RecentActivityStore.activeAccount(context)
        val rowSpecs = listOf(
            Triple(R.id.widget_item_0, R.id.widget_item_0_title, R.id.widget_item_0_snippet),
            Triple(R.id.widget_item_1, R.id.widget_item_1_title, R.id.widget_item_1_snippet),
            Triple(R.id.widget_item_2, R.id.widget_item_2_title, R.id.widget_item_2_snippet),
        )

        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_recent_activity).apply {
                setTextViewText(R.id.widget_account_label, activeLabel)
                setTextViewText(
                    R.id.widget_tab_calls,
                    tabLabel(context.getString(R.string.widget_calls_tab), snapshot.unreadCalls),
                )
                setTextViewText(
                    R.id.widget_tab_messages,
                    tabLabel(context.getString(R.string.widget_messages_tab), snapshot.unreadMessages),
                )
                setTextViewText(
                    R.id.widget_tab_voicemail,
                    tabLabel(context.getString(R.string.widget_voicemail_tab), snapshot.unreadVoicemails),
                )

                setOnClickPendingIntent(
                    R.id.widget_compose_btn,
                    launchPendingIntent(
                        context,
                        appWidgetId * 20 + 1,
                        IntentRouter.ACTION_SHORTCUT_NEW_MESSAGE,
                        activeId,
                    ),
                )
                setOnClickPendingIntent(
                    R.id.widget_tab_calls,
                    launchPendingIntent(
                        context,
                        appWidgetId * 20 + 2,
                        IntentRouter.ACTION_SHORTCUT_CALLS,
                        activeId,
                    ),
                )
                setOnClickPendingIntent(
                    R.id.widget_tab_messages,
                    launchPendingIntent(
                        context,
                        appWidgetId * 20 + 3,
                        IntentRouter.ACTION_SHORTCUT_MESSAGES,
                        activeId,
                    ),
                )
                setOnClickPendingIntent(
                    R.id.widget_tab_voicemail,
                    launchPendingIntent(
                        context,
                        appWidgetId * 20 + 4,
                        IntentRouter.ACTION_SHORTCUT_VOICEMAIL,
                        activeId,
                    ),
                )

                val items = snapshot.items.take(rowSpecs.size)
                setViewVisibility(
                    R.id.widget_empty_view,
                    if (items.isEmpty()) View.VISIBLE else View.GONE,
                )

                for ((index, ids) in rowSpecs.withIndex()) {
                    val (rowId, titleId, snippetId) = ids
                    val item = items.getOrNull(index)
                    if (item == null) {
                        setViewVisibility(rowId, View.GONE)
                    } else {
                        setViewVisibility(rowId, View.VISIBLE)
                        val titlePrefix = if (item.unread) "• " else ""
                        val accountSuffix = if (item.accountLabel.isNotBlank() && item.accountLabel != activeLabel) {
                            " (${item.accountLabel})"
                        } else {
                            ""
                        }
                        setTextViewText(titleId, "$titlePrefix${item.title}$accountSuffix")
                        setTextViewText(snippetId, item.snippet.ifBlank { item.category.name.lowercase() })
                        val sectionAction = when (item.category) {
                            NotificationCategory.CALLS -> IntentRouter.ACTION_SHORTCUT_CALLS
                            NotificationCategory.VOICEMAIL -> IntentRouter.ACTION_SHORTCUT_VOICEMAIL
                            NotificationCategory.MESSAGES -> IntentRouter.ACTION_SHORTCUT_MESSAGES
                        }
                        setOnClickPendingIntent(
                            rowId,
                            launchPendingIntent(
                                context,
                                appWidgetId * 20 + 10 + index,
                                sectionAction,
                                item.accountId,
                            ),
                        )
                    }
                }
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    private fun tabLabel(base: String, count: Int): String =
        if (count > 0) "$base ($count)" else base

    private fun launchPendingIntent(
        context: Context,
        requestCode: Int,
        action: String,
        accountId: String,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            this.action = action
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(IntentRouter.EXTRA_ACCOUNT_ID, accountId)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
