package app.gvoicewv.call

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.core.content.IntentCompat

/**
 * Manages a lightweight [MediaSession] during incoming ringing and active calls so hardware
 * volume buttons silence the incoming ringtone without declining the call and Bluetooth/wired
 * headset hook buttons control Answer, Mute, and Hang Up.
 */
internal class CallMediaButtonController(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSession: MediaSession? = null
    private var ringSilencedThisRing = false

    fun startRingingMonitor(
        onSilenceRing: () -> Unit,
        onAnswer: () -> Unit,
        onDecline: () -> Unit,
    ) {
        ringSilencedThisRing = false
        val session = ensureSession() ?: return

        val volumeProvider = object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
            override fun onAdjustVolume(direction: Int) {
                if (direction != 0 && !ringSilencedThisRing) {
                    ringSilencedThisRing = true
                    mainHandler.post { onSilenceRing() }
                }
            }
        }

        session.setCallback(
            object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val event = IntentCompat.getParcelableExtra(
                        mediaButtonIntent,
                        Intent.EXTRA_KEY_EVENT,
                        KeyEvent::class.java,
                    ) ?: return super.onMediaButtonEvent(mediaButtonIntent)
                    val action = MediaButtonActionPolicy.resolveRingingKey(event.keyCode)
                    if (action == RingingMediaAction.NONE) {
                        return super.onMediaButtonEvent(mediaButtonIntent)
                    }
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        mainHandler.post {
                            when (action) {
                                RingingMediaAction.ANSWER -> onAnswer()
                                RingingMediaAction.DECLINE -> onDecline()
                                RingingMediaAction.SILENCE -> {
                                    if (!ringSilencedThisRing) {
                                        ringSilencedThisRing = true
                                        onSilenceRing()
                                    }
                                }
                                RingingMediaAction.NONE -> Unit
                            }
                        }
                    }
                    return true
                }
            },
            mainHandler,
        )
        session.setPlaybackToRemote(volumeProvider)
        updatePlaybackState(session, PlaybackState.STATE_PLAYING)
        session.isActive = true
    }

    fun startActiveCallMonitor(
        onToggleMute: () -> Unit,
        onEndCall: () -> Unit,
    ) {
        ringSilencedThisRing = false
        val session = ensureSession() ?: return
        session.setPlaybackToLocal(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        session.setCallback(
            object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val event = IntentCompat.getParcelableExtra(
                        mediaButtonIntent,
                        Intent.EXTRA_KEY_EVENT,
                        KeyEvent::class.java,
                    ) ?: return super.onMediaButtonEvent(mediaButtonIntent)
                    val action = MediaButtonActionPolicy.resolveActiveCallKey(event.keyCode)
                    if (action == ActiveCallMediaAction.NONE) {
                        return super.onMediaButtonEvent(mediaButtonIntent)
                    }
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        mainHandler.post {
                            when (action) {
                                ActiveCallMediaAction.TOGGLE_MUTE -> onToggleMute()
                                ActiveCallMediaAction.END_CALL -> onEndCall()
                                ActiveCallMediaAction.NONE -> Unit
                            }
                        }
                    }
                    return true
                }
            },
            mainHandler,
        )
        updatePlaybackState(session, PlaybackState.STATE_PLAYING)
        session.isActive = true
    }

    fun stopRingingVolumeIntercept() {
        val session = mediaSession ?: return
        runCatching {
            session.setPlaybackToLocal(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
        }
    }

    fun stop() {
        ringSilencedThisRing = false
        val session = mediaSession ?: return
        mediaSession = null
        runCatching {
            session.isActive = false
            session.setCallback(null)
            session.release()
        }
    }

    private fun ensureSession(): MediaSession? =
        mediaSession ?: runCatching {
            MediaSession(appContext, SESSION_TAG).also { mediaSession = it }
        }.getOrNull()

    private fun updatePlaybackState(session: MediaSession, state: Int) {
        val playbackState = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_STOP,
            )
            .setState(state, 0L, 1.0f)
            .build()
        runCatching { session.setPlaybackState(playbackState) }
    }

    private companion object {
        const val SESSION_TAG = "gvoicewv:CallMediaSession"
    }
}
