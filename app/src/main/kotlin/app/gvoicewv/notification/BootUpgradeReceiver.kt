package app.gvoicewv.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.gvoicewv.account.AccountRegistry
import app.gvoicewv.data.AppPreferences
import app.gvoicewv.intent.ConversationShortcutManager
import app.gvoicewv.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Restores per-account notification channels, dynamic shortcuts, home-screen widgets, and
 * background keep-alive status (with Android 15+ FGS fallback notification) after reboot or update.
 */
class BootUpgradeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val settings = AppPreferences(appContext).settings.first()
                val accounts = AccountRegistry(appContext).accounts.first()
                NotificationHelper.syncAccountChannelGroups(appContext, accounts)
                NotificationHelper.setFeatureFlags(
                    contactEnrichment = settings.contactEnrichmentEnabled,
                    bubbles = settings.bubblesEnabled,
                )
                ConversationShortcutManager.syncAccountShortcuts(appContext, accounts)
                WidgetUpdater.updateAll(appContext)
                if (settings.backgroundNotifications) {
                    KeepAliveService.syncOrNotifyReconnect(appContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
