package app.gvoicewv.call

import android.view.KeyEvent
import app.gvoicewv.web.FlatJsonParser

enum class CallAudioRoute {
    EARPIECE,
    SPEAKER,
    BLUETOOTH,
    WIRED_HEADSET,
}

data class IncomingCallInfo(
    val callerTitle: String,
    val callerSubtitle: String = "",
)

data class CallUiState(
    val isCallActive: Boolean = false,
    val activeRoute: CallAudioRoute = CallAudioRoute.EARPIECE,
    val availableRoutes: Set<CallAudioRoute> = setOf(
        CallAudioRoute.EARPIECE,
        CallAudioRoute.SPEAKER,
    ),
    val incomingCall: IncomingCallInfo? = null,
    val activeCallerName: String? = null,
    /** Account that owns the current/ringing call, or `null` when idle. */
    val accountId: String? = null,
    val accountLabel: String? = null,
    val isMuted: Boolean = false,
    val isRingSilenced: Boolean = false,
    val isTelecomManaged: Boolean = false,
)

data class VoicemailPlaybackState(
    val isPlaying: Boolean = false,
    val activeRoute: CallAudioRoute = CallAudioRoute.SPEAKER,
    val availableRoutes: Set<CallAudioRoute> = setOf(
        CallAudioRoute.EARPIECE,
        CallAudioRoute.SPEAKER,
    ),
)

sealed interface CallBridgeAction {
    data object CallStarted : CallBridgeAction
    data object CallEnded : CallBridgeAction
    data class IncomingCallStarted(
        val callerTitle: String,
        val callerSubtitle: String,
    ) : CallBridgeAction
    data object IncomingCallEnded : CallBridgeAction
    data class MuteStateChanged(val muted: Boolean) : CallBridgeAction
    data class OutgoingCallerUpdated(val callerTitle: String) : CallBridgeAction
}

/**
 * Pure-Kotlin audio routing and proximity policy for active WebRTC calls.
 */
object CallAudioRoutePolicy {

    private val NON_SPEAKER_PRIORITY = listOf(
        CallAudioRoute.BLUETOOTH,
        CallAudioRoute.WIRED_HEADSET,
        CallAudioRoute.EARPIECE,
    )

    fun selectDefaultRoute(available: Set<CallAudioRoute>): CallAudioRoute =
        NON_SPEAKER_PRIORITY.firstOrNull { it in available } ?: CallAudioRoute.SPEAKER

    fun nextToggleRoute(
        current: CallAudioRoute,
        available: Set<CallAudioRoute>,
    ): CallAudioRoute =
        if (current == CallAudioRoute.SPEAKER) {
            selectDefaultRoute(available)
        } else {
            CallAudioRoute.SPEAKER
        }

    fun shouldEnableProximityScreenOff(
        isCallActive: Boolean,
        activeRoute: CallAudioRoute,
    ): Boolean = isCallActive && activeRoute == CallAudioRoute.EARPIECE
}

/**
 * Pure-Kotlin audio routing and proximity policy for voicemail / audio-clip playback.
 * Unlike live calls, voicemail playback defaults to external outputs (Bluetooth / wired / speaker)
 * and engages the earpiece + proximity lock only when explicitly chosen by the user.
 */
object VoicemailAudioPolicy {

    private val DEFAULT_PRIORITY = listOf(
        CallAudioRoute.BLUETOOTH,
        CallAudioRoute.WIRED_HEADSET,
        CallAudioRoute.SPEAKER,
    )

    fun selectDefaultRoute(available: Set<CallAudioRoute>): CallAudioRoute =
        DEFAULT_PRIORITY.firstOrNull { it in available } ?: CallAudioRoute.SPEAKER

    fun shouldEnableProximityScreenOff(
        isPlaying: Boolean,
        activeRoute: CallAudioRoute,
    ): Boolean = isPlaying && activeRoute == CallAudioRoute.EARPIECE
}

enum class RingingMediaAction {
    ANSWER,
    DECLINE,
    SILENCE,
    NONE,
}

enum class ActiveCallMediaAction {
    TOGGLE_MUTE,
    END_CALL,
    NONE,
}

/**
 * Pure-Kotlin policy mapping hardware/headset [KeyEvent] key codes to call actions.
 */
object MediaButtonActionPolicy {

    fun resolveRingingKey(keyCode: Int): RingingMediaAction =
        when (keyCode) {
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_CALL,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> RingingMediaAction.ANSWER

            KeyEvent.KEYCODE_ENDCALL,
            KeyEvent.KEYCODE_MEDIA_STOP,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> RingingMediaAction.DECLINE

            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE -> RingingMediaAction.SILENCE

            else -> RingingMediaAction.NONE
        }

    fun resolveActiveCallKey(keyCode: Int): ActiveCallMediaAction =
        when (keyCode) {
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MUTE -> ActiveCallMediaAction.TOGGLE_MUTE

            KeyEvent.KEYCODE_ENDCALL,
            KeyEvent.KEYCODE_MEDIA_STOP -> ActiveCallMediaAction.END_CALL

            else -> ActiveCallMediaAction.NONE
        }
}

/**
 * Pure-Kotlin parser for WebRTC call lifecycle messages received from the voice web origin.
 * Avoids `org.json.JSONObject` so unit tests run directly on the JVM.
 */
object CallBridgeParser {
    private const val MAX_PAYLOAD_LENGTH = 4_096
    private const val MAX_CALLER_FIELD_LENGTH = 160
    private const val DEFAULT_INCOMING_CALLER = "Incoming call"

    fun parse(rawJson: String): CallBridgeAction? {
        if (rawJson.isBlank() || rawJson.length > MAX_PAYLOAD_LENGTH) return null
        val fields = FlatJsonParser.parseObject(rawJson) ?: return null
        return when (fields["type"] as? String) {
            "call_started" -> CallBridgeAction.CallStarted
            "call_ended" -> CallBridgeAction.CallEnded
            "incoming_call_started" -> {
                val title = (fields["callerTitle"] as? String)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.take(MAX_CALLER_FIELD_LENGTH)
                    ?: DEFAULT_INCOMING_CALLER
                val subtitle = (fields["callerSubtitle"] as? String)
                    ?.trim()
                    .orEmpty()
                    .take(MAX_CALLER_FIELD_LENGTH)
                CallBridgeAction.IncomingCallStarted(
                    callerTitle = title,
                    callerSubtitle = subtitle,
                )
            }
            "incoming_call_ended" -> CallBridgeAction.IncomingCallEnded
            "mute_changed" -> {
                val muted = fields["muted"] as? Boolean ?: return null
                CallBridgeAction.MuteStateChanged(muted = muted)
            }
            "active_caller" -> {
                val title = (fields["callerTitle"] as? String)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.take(MAX_CALLER_FIELD_LENGTH)
                    ?: return null
                CallBridgeAction.OutgoingCallerUpdated(callerTitle = title)
            }
            else -> null
        }
    }
}

private val PHONE_CANDIDATE_REGEX = Regex("""(?<!\w)(\+?\d[\d\s().-]{5,}\d)(?!\w)""")

/**
 * Extracts a dialable phone number (`+` and digits, 7..15 digits) from caller title/subtitle text,
 * or returns `null` when none is present.
 */
internal fun extractDialablePhoneNumber(vararg candidates: String?): String? {
    for (raw in candidates) {
        if (raw.isNullOrBlank()) continue
        for (match in PHONE_CANDIDATE_REGEX.findAll(raw)) {
            val normalized = buildString {
                for (ch in match.value) {
                    if (ch.isDigit() || (ch == '+' && isEmpty())) {
                        append(ch)
                    }
                }
            }
            val digitCount = normalized.count { it.isDigit() }
            if (digitCount in 7..15) {
                return normalized
            }
        }
    }
    return null
}
