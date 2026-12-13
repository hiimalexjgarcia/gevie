package app.gvoicewv.notification

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import app.gvoicewv.MainActivity
import app.gvoicewv.R
import app.gvoicewv.call.CallAudioRoute
import app.gvoicewv.call.CallForegroundService
import app.gvoicewv.call.CallUiState
import app.gvoicewv.call.IncomingCallActionReceiver

/**
 * Builds the immutable [Notification] objects for incoming calls, the keep-alive service,
 * and the active-call foreground service. Channel registration and posting live in
 * [NotificationHelper]; this object only assembles the notifications themselves.
 */
internal object NotificationBuilders {

    fun buildIncomingCallNotification(
        context: Context,
        callerTitle: String,
        callerSubtitle: String,
        accountLabel: String? = null,
    ): Notification {
        NotificationHelper.ensureChannels(context)

        val defaultIncoming = context.getString(R.string.incoming_call_default_title)
        val cleanTitle = callerTitle.trim().ifBlank { defaultIncoming }
        val cleanSubtitle = callerSubtitle.trim().ifBlank {
            if (cleanTitle.equals(defaultIncoming, ignoreCase = true)) {
                context.getString(R.string.app_name)
            } else {
                defaultIncoming
            }
        }
        val caller = Person.Builder()
            .setName(cleanTitle)
            .setImportant(true)
            .build()

        val fullScreenPendingIntent = activityPendingIntent(
            context,
            NotificationHelper.INCOMING_CALL_NOTIFICATION_ID,
            mainActivityIntent(
                context,
                action = NotificationHelper.ACTION_INCOMING_CALL_FULL_SCREEN,
                newTask = true,
            ),
        )
        val answerPendingIntent = activityPendingIntent(
            context,
            NotificationHelper.INCOMING_CALL_NOTIFICATION_ID + 1,
            mainActivityIntent(
                context,
                action = NotificationHelper.ACTION_ANSWER_INCOMING_CALL,
                newTask = true,
            ),
        )
        val declineIntent = Intent(context, IncomingCallActionReceiver::class.java).apply {
            action = NotificationHelper.ACTION_DECLINE_INCOMING_CALL
        }
        val declinePendingIntent = broadcastPendingIntent(
            context,
            NotificationHelper.INCOMING_CALL_NOTIFICATION_ID + 2,
            declineIntent,
        )

        val builder = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_INCOMING_CALL)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(cleanTitle)
            .setContentText(cleanSubtitle)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(fullScreenPendingIntent)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    caller,
                    declinePendingIntent,
                    answerPendingIntent,
                ),
            )

        NotificationHelper.applyAccountGroup(builder, accountLabel)

        return builder
            .build()
            .apply {
                flags = flags or Notification.FLAG_INSISTENT
            }
    }

    fun buildKeepAliveNotification(context: Context): Notification {
        NotificationHelper.ensureChannels(context)

        val contentIntent = activityPendingIntent(
            context,
            NotificationHelper.KEEP_ALIVE_NOTIFICATION_ID,
            mainActivityIntent(context),
        )
        val stopIntent = Intent(context, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_STOP_KEEP_ALIVE
        }
        val stopPendingIntent = servicePendingIntent(
            context,
            NotificationHelper.KEEP_ALIVE_NOTIFICATION_ID + 1,
            stopIntent,
        )

        return NotificationCompat.Builder(context, NotificationChannels.CHANNEL_KEEP_ALIVE)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(context.getString(R.string.keep_alive_notif_title))
            .setContentText(context.getString(R.string.keep_alive_notif_text))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentIntent)
            .addAction(0, context.getString(R.string.keep_alive_stop_action), stopPendingIntent)
            .build()
    }

    fun buildActiveCallNotification(context: Context, callState: CallUiState): Notification {
        NotificationHelper.ensureChannels(context)

        val contentIntent = activityPendingIntent(
            context,
            NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID,
            mainActivityIntent(context),
        )
        val toggleSpeakerIntent = Intent(context, CallForegroundService::class.java).apply {
            action = CallForegroundService.ACTION_TOGGLE_SPEAKER
        }
        val toggleSpeakerPendingIntent = servicePendingIntent(
            context,
            NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID + 1,
            toggleSpeakerIntent,
        )
        val endCallIntent = Intent(context, CallForegroundService::class.java).apply {
            action = CallForegroundService.ACTION_END_CALL
        }
        val endCallPendingIntent = servicePendingIntent(
            context,
            NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID + 2,
            endCallIntent,
        )

        val routeRes = when (callState.activeRoute) {
            CallAudioRoute.EARPIECE -> R.string.call_audio_route_earpiece
            CallAudioRoute.SPEAKER -> R.string.call_audio_route_speaker
            CallAudioRoute.BLUETOOTH -> R.string.call_audio_route_bluetooth
            CallAudioRoute.WIRED_HEADSET -> R.string.call_audio_route_headset
        }
        val speakerActionRes = if (callState.activeRoute == CallAudioRoute.SPEAKER) {
            R.string.call_action_speaker_off
        } else {
            R.string.call_action_speaker_on
        }

        val callerLabel = callState.activeCallerName
            ?.trim()
            .orEmpty()
            .ifBlank { context.getString(R.string.active_call_notif_title) }
        val caller = Person.Builder()
            .setName(callerLabel)
            .setImportant(true)
            .build()

        val builder = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(callerLabel)
            .setContentText(context.getString(routeRes))
            .setOngoing(true)
            .setSilent(true)
            .setUsesChronometer(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(contentIntent)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(caller, endCallPendingIntent))
            .addAction(0, context.getString(speakerActionRes), toggleSpeakerPendingIntent)

        val accountLabel = callState.accountLabel?.trim().orEmpty()
        if (accountLabel.isNotEmpty()) {
            builder.setSubText(accountLabel)
        }

        return builder.build()
    }

    private fun mainActivityIntent(
        context: Context,
        action: String? = null,
        newTask: Boolean = false,
    ): Intent =
        Intent(context, MainActivity::class.java).apply {
            if (action != null) this.action = action
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (newTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun activityPendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun servicePendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun broadcastPendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}