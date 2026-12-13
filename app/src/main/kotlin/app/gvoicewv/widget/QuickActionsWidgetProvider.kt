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

/**
 * Compact 4x1 home-screen widget showing the active account, unread alert badge, and one-tap
 * shortcuts to Calls, Messages, and Voicemail.
 */
class QuickActionsWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val snapshot = RecentActivityStore.snapshot(context)
        val (activeId, activeLabel) = RecentActivityStore.activeAccount(context)
        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_quick_actions).apply {
                setTextViewText(R.id.widget_account_label, activeLabel)
                if (snapshot.totalUnread > 0) {
                    setViewVisibility(R.id.widget_unread_badge, View.VISIBLE)
                    setTextViewText(R.id.widget_unread_badge, snapshot.totalUnread.toString())
                } else {
                    setViewVisibility(R.id.widget_unread_badge, View.GONE)
                }

                setOnClickPendingIntent(
                    R.id.widget_root,
                    launchPendingIntent(context, appWidgetId * 10 + 1, null, activeId),
                )
                setOnClickPendingIntent(
                    R.id.widget_btn_calls,
                    launchPendingIntent(
                        context,
                        appWidgetId * 10 + 2,
                        IntentRouter.ACTION_SHORTCUT_CALLS,
                        activeId,
                    ),
                )
                setOnClickPendingIntent(
                    R.id.widget_btn_messages,
                    launchPendingIntent(
                        context,
                        appWidgetId * 10 + 3,
                        IntentRouter.ACTION_SHORTCUT_MESSAGES,
                        activeId,
                    ),
                )
                setOnClickPendingIntent(
                    R.id.widget_btn_voicemail,
                    launchPendingIntent(
                        context,
                        appWidgetId * 10 + 4,
                        IntentRouter.ACTION_SHORTCUT_VOICEMAIL,
                        activeId,
                    ),
                )
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    private fun launchPendingIntent(
        context: Context,
        requestCode: Int,
        action: String?,
        accountId: String,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            this.action = action ?: Intent.ACTION_MAIN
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
