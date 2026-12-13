package app.gvoicewv.notification

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.gvoicewv.data.AppPreferences
import app.gvoicewv.web.WebEngineHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Optional low-priority foreground service that keeps the embedded web app
 * WebView stream active for incoming message notifications while minimized.
 */
class KeepAliveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationHelper.ensureChannels(this)
        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NotificationHelper.KEEP_ALIVE_NOTIFICATION_ID,
            NotificationHelper.buildKeepAliveNotification(this),
            foregroundType,
        )

        if (intent?.action == ACTION_STOP_KEEP_ALIVE) {
            serviceScope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { AppPreferences(applicationContext).setBackgroundNotifications(false) }
                }
                ServiceCompat.stopForeground(
                    this@KeepAliveService,
                    ServiceCompat.STOP_FOREGROUND_REMOVE,
                )
                WebEngineHost.stopBackgroundHosting()
                stopSelf()
            }
            return START_NOT_STICKY
        }

        NotificationHelper.cancelReconnectNotification(this)
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP_KEEP_ALIVE = "app.gvoicewv.action.STOP_KEEP_ALIVE"

        fun sync(context: Context, shouldRun: Boolean) {
            val serviceIntent = Intent(context, KeepAliveService::class.java)
            if (shouldRun && NotificationHelper.canPostNotifications(context)) {
                runCatching { ContextCompat.startForegroundService(context, serviceIntent) }
            } else {
                runCatching { context.stopService(serviceIntent) }
            }
        }

        /**
         * Attempts to start [KeepAliveService] from a background receiver (boot or app upgrade).
         * On Android 12+/15+ where foreground service launch from background/boot may be blocked,
         * falls back to posting a tap-to-reconnect notification.
         */
        fun syncOrNotifyReconnect(context: Context) {
            val appContext = context.applicationContext
            if (!NotificationHelper.canPostNotifications(appContext)) return
            val serviceIntent = Intent(appContext, KeepAliveService::class.java)
            val started = try {
                ContextCompat.startForegroundService(appContext, serviceIntent)
                true
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalStateException) {
                false
            }
            if (!started) {
                NotificationHelper.showReconnectNotification(appContext)
            }
        }
    }
}
