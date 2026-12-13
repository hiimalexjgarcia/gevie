package app.gvoicewv.call

import android.content.Context
import android.os.PowerManager

/**
 * Owns the proximity screen-off wake lock used while a call or voicemail playback is active on
 * the earpiece. Callers are responsible for any surrounding lock.
 */
internal class ProximityWakeLockController(context: Context) {

    private val powerManager: PowerManager? =
        context.applicationContext.getSystemService(PowerManager::class.java)
    private var proximityWakeLock: PowerManager.WakeLock? = null

    fun sync(callState: CallUiState) {
        syncEnabled(
            CallAudioRoutePolicy.shouldEnableProximityScreenOff(
                callState.isCallActive,
                callState.activeRoute,
            ),
        )
    }

    fun syncEnabled(enabled: Boolean) {
        if (enabled) {
            val pm = powerManager ?: return
            if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
            val wakeLock = proximityWakeLock ?: pm.newWakeLock(
                PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                PROXIMITY_WAKELOCK_TAG,
            ).apply {
                setReferenceCounted(false)
                proximityWakeLock = this
            }
            if (!wakeLock.isHeld) {
                runCatching { wakeLock.acquire(PROXIMITY_TIMEOUT_MS) }
            }
        } else {
            release()
        }
    }

    fun release() {
        val wakeLock = proximityWakeLock ?: return
        if (wakeLock.isHeld) {
            runCatching { wakeLock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
        }
    }

    private companion object {
        const val PROXIMITY_WAKELOCK_TAG = "gvoicewv:CallProximity"
        const val PROXIMITY_TIMEOUT_MS = 4L * 60L * 60L * 1000L
    }
}
