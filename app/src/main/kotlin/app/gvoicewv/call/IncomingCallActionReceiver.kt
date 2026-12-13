package app.gvoicewv.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.gvoicewv.notification.NotificationHelper

/**
 * Handles background notification actions (such as declining or silencing a ringing incoming
 * call) without launching or bringing the Activity to the foreground.
 */
class IncomingCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            NotificationHelper.ACTION_DECLINE_INCOMING_CALL -> {
                CallSessionCoordinator.declineIncomingCall(context.applicationContext)
            }

            NotificationHelper.ACTION_SILENCE_INCOMING_CALL -> {
                CallSessionCoordinator.silenceIncomingRing(context.applicationContext)
            }
        }
    }
}
