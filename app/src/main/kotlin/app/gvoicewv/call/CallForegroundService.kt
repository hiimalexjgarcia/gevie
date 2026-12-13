package app.gvoicewv.call

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.gvoicewv.notification.NotificationHelper

/**
 * Foreground service active during live WebRTC calls so two-way microphone
 * and call audio continue uninterrupted when the screen locks or the app is backgrounded.
 */
class CallForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationHelper.ensureChannels(this)

        when (intent?.action) {
            ACTION_STOP_CALL -> {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_SPEAKER -> {
                CallSessionCoordinator.toggleSpeaker(applicationContext)
                promoteToForeground()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_MUTE -> {
                CallSessionCoordinator.toggleMute(applicationContext)
                promoteToForeground()
                return START_NOT_STICKY
            }

            ACTION_END_CALL -> {
                promoteToForeground()
                CallSessionCoordinator.requestEndCall(applicationContext)
                return START_NOT_STICKY
            }

            else -> {
                promoteToForeground()
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        if (CallSessionCoordinator.state.value.isCallActive) {
            CallSessionCoordinator.stopAudioOnly()
        }
        super.onDestroy()
    }

    private fun promoteToForeground() {
        val notification = NotificationHelper.buildActiveCallNotification(
            this,
            CallSessionCoordinator.state.value,
        )
        val foregroundType = resolveForegroundServiceType()
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID,
                notification,
                foregroundType,
            )
        }.isSuccess
        if (!started && (foregroundType and ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL) != 0) {
            val fallbackType = foregroundType and ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL.inv()
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID,
                    notification,
                    fallbackType,
                )
            }
        }
    }

    private fun resolveForegroundServiceType(): Int {
        val usePhoneCall = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            CallSessionCoordinator.state.value.isTelecomManaged &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.MANAGE_OWN_CALLS) ==
            PackageManager.PERMISSION_GRANTED
        val phoneCallBit = if (usePhoneCall && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        } else {
            0
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val hasRecordAudio = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            return if (hasRecordAudio) {
                phoneCallBit or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                phoneCallBit or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
        }
        return phoneCallBit or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    }

    companion object {
        const val ACTION_START_CALL = "app.gvoicewv.action.START_CALL"
        const val ACTION_UPDATE_NOTIFICATION = "app.gvoicewv.action.UPDATE_CALL_NOTIFICATION"
        const val ACTION_TOGGLE_SPEAKER = "app.gvoicewv.action.TOGGLE_CALL_SPEAKER"
        const val ACTION_TOGGLE_MUTE = "app.gvoicewv.action.TOGGLE_CALL_MUTE"
        const val ACTION_END_CALL = "app.gvoicewv.action.END_CALL"
        const val ACTION_STOP_CALL = "app.gvoicewv.action.STOP_CALL"

        fun start(context: Context) {
            val intent = Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_START_CALL
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun updateNotification(context: Context) {
            val intent = Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_UPDATE_NOTIFICATION
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, CallForegroundService::class.java)
            runCatching { context.stopService(intent) }
        }
    }
}
