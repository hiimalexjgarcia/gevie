package app.gvoicewv.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Triggers updates for all installed Gevie home-screen app widgets.
 */
internal object WidgetUpdater {

    private val PROVIDER_CLASSES = listOf(
        "app.gvoicewv.widget.QuickActionsWidgetProvider",
        "app.gvoicewv.widget.RecentActivityWidgetProvider",
    )

    fun updateAll(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return
        for (className in PROVIDER_CLASSES) {
            runCatching {
                val component = ComponentName(appContext, className)
                val ids = manager.getAppWidgetIds(component)
                if (ids.isNotEmpty()) {
                    val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
                        setComponent(component)
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    }
                    appContext.sendBroadcast(intent)
                }
            }
        }
    }
}
