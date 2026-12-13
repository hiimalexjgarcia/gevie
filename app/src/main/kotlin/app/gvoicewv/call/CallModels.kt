package app.gvoicewv.call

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
)

sealed interface CallBridgeAction {
    data object CallStarted : CallBridgeAction
    data object CallEnded : CallBridgeAction
    data class IncomingCallStarted(
        val callerTitle: String,
        val callerSubtitle: String,
    ) : CallBridgeAction
    data object IncomingCallEnded : CallBridgeAction
}

/**
 * Pure-Kotlin audio routing and proximity policy for active Google Voice WebRTC calls.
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
 * Pure-Kotlin parser for WebRTC call lifecycle messages received from `https://voice.google.com`.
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
            else -> null
        }
    }
}
