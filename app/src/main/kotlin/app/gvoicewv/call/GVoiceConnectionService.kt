package app.gvoicewv.call

import android.content.Context
import android.net.Uri
import android.os.Build
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import androidx.annotation.RequiresApi
import app.gvoicewv.R

/**
 * Self-managed Android [ConnectionService] for Gevie WebRTC calls so system UI,
 * Bluetooth HFP car head units, Android Auto, Wear OS, and cellular call arbitration treat
 * Gevie calls as first-class VoIP calls.
 */
class GVoiceConnectionService : ConnectionService() {

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ): Connection {
        val pending = GVoiceTelecomManager.consumePendingCall(expectedIncoming = true)
            ?: return Connection.createCanceledConnection()

        val connection = GVoiceConnection(applicationContext).apply {
            setInitializing()
            val displayName = pending.callerTitle.ifBlank {
                getString(R.string.incoming_call_default_title)
            }
            setCallerDisplayName(displayName, android.telecom.TelecomManager.PRESENTATION_ALLOWED)
            val address = request?.address ?: pending.callerNumber?.let {
                Uri.fromParts(PhoneAccount.SCHEME_TEL, it, null)
            }
            if (address != null) {
                setAddress(address, android.telecom.TelecomManager.PRESENTATION_ALLOWED)
            }
            setRinging()
            setInitialized()
        }
        GVoiceTelecomManager.setActiveConnection(connection)
        return connection
    }

    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ) {
        GVoiceTelecomManager.consumePendingCall(expectedIncoming = true)
        CallSessionCoordinator.onTelecomConnectionUnavailable(applicationContext)
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ): Connection {
        val pending = GVoiceTelecomManager.consumePendingCall(expectedIncoming = false)
            ?: return Connection.createCanceledConnection()

        val connection = GVoiceConnection(applicationContext).apply {
            setInitializing()
            if (pending.callerTitle.isNotBlank()) {
                setCallerDisplayName(
                    pending.callerTitle,
                    android.telecom.TelecomManager.PRESENTATION_ALLOWED,
                )
            }
            val address = request?.address ?: pending.callerNumber?.let {
                Uri.fromParts(PhoneAccount.SCHEME_TEL, it, null)
            }
            if (address != null) {
                setAddress(address, android.telecom.TelecomManager.PRESENTATION_ALLOWED)
            }
            setActive()
            setInitialized()
        }
        GVoiceTelecomManager.setActiveConnection(connection)
        return connection
    }

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?,
    ) {
        GVoiceTelecomManager.consumePendingCall(expectedIncoming = false)
        CallSessionCoordinator.onTelecomConnectionUnavailable(applicationContext)
    }
}

internal class GVoiceConnection(
    private val appContext: Context,
) : Connection() {

    @Volatile
    private var locallyDisconnecting = false

    @Volatile
    private var availableEndpoints: List<CallEndpoint> = emptyList()

    @Volatile
    private var lastKnownMuted = false

    init {
        connectionProperties = PROPERTY_SELF_MANAGED
        audioModeIsVoip = true
        connectionCapabilities = CAPABILITY_MUTE or CAPABILITY_SUPPORT_HOLD or CAPABILITY_HOLD
    }

    fun markActive() {
        if (state != STATE_ACTIVE && !locallyDisconnecting) {
            setActive()
        }
    }

    fun setLocallyMuted(muted: Boolean) {
        lastKnownMuted = muted
    }

    fun disconnectLocally(cause: DisconnectCause) {
        locallyDisconnecting = true
        GVoiceTelecomManager.clearConnectionIfSame(this)
        runCatching {
            setDisconnected(cause)
            destroy()
        }
    }

    fun requestRoute(context: Context, route: CallAudioRoute) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            requestEndpointRouteApi34(context, route)
        } else {
            @Suppress("DEPRECATION")
            val legacyMask = when (route) {
                CallAudioRoute.BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
                CallAudioRoute.WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
                CallAudioRoute.SPEAKER -> CallAudioState.ROUTE_SPEAKER
                CallAudioRoute.EARPIECE -> CallAudioState.ROUTE_EARPIECE
            }
            @Suppress("DEPRECATION")
            runCatching { setAudioRoute(legacyMask) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun requestEndpointRouteApi34(context: Context, route: CallAudioRoute) {
        val targetType = when (route) {
            CallAudioRoute.BLUETOOTH -> CallEndpoint.TYPE_BLUETOOTH
            CallAudioRoute.WIRED_HEADSET -> CallEndpoint.TYPE_WIRED_HEADSET
            CallAudioRoute.SPEAKER -> CallEndpoint.TYPE_SPEAKER
            CallAudioRoute.EARPIECE -> CallEndpoint.TYPE_EARPIECE
        }
        val endpoint = availableEndpoints.firstOrNull { it.endpointType == targetType } ?: return
        runCatching {
            requestCallEndpointChange(endpoint, context.mainExecutor) {}
        }
    }

    override fun onShowIncomingCallUi() {
        CallSessionCoordinator.onTelecomShowIncomingUi(appContext)
    }

    override fun onAnswer() {
        if (locallyDisconnecting) return
        setActive()
        CallSessionCoordinator.answerIncomingCallFromTelecom(appContext)
    }

    override fun onReject() {
        if (locallyDisconnecting) return
        disconnectLocally(DisconnectCause(DisconnectCause.REJECTED))
        CallSessionCoordinator.declineIncomingCall(appContext)
    }

    override fun onDisconnect() {
        if (locallyDisconnecting) return
        disconnectLocally(DisconnectCause(DisconnectCause.LOCAL))
        CallSessionCoordinator.requestEndCall(appContext)
    }

    override fun onAbort() {
        if (locallyDisconnecting) return
        disconnectLocally(DisconnectCause(DisconnectCause.CANCELED))
        CallSessionCoordinator.requestEndCall(appContext)
    }

    override fun onHold() {
        if (locallyDisconnecting) return
        setOnHold()
        CallSessionCoordinator.setCallMuted(appContext, true)
    }

    override fun onUnhold() {
        if (locallyDisconnecting) return
        setActive()
        CallSessionCoordinator.setCallMuted(appContext, false)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onCallAudioStateChanged(state: CallAudioState?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE || state == null) return
        val mapped = when (state.route) {
            CallAudioState.ROUTE_BLUETOOTH -> CallAudioRoute.BLUETOOTH
            CallAudioState.ROUTE_WIRED_HEADSET -> CallAudioRoute.WIRED_HEADSET
            CallAudioState.ROUTE_SPEAKER -> CallAudioRoute.SPEAKER
            CallAudioState.ROUTE_EARPIECE -> CallAudioRoute.EARPIECE
            else -> null
        }
        if (mapped != null) {
            CallSessionCoordinator.onTelecomAudioRouteChanged(appContext, mapped)
        }
        if (state.isMuted != lastKnownMuted) {
            lastKnownMuted = state.isMuted
            CallSessionCoordinator.onTelecomMuteChanged(appContext, state.isMuted)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        this.availableEndpoints = availableEndpoints
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        val mapped = when (callEndpoint.endpointType) {
            CallEndpoint.TYPE_BLUETOOTH -> CallAudioRoute.BLUETOOTH
            CallEndpoint.TYPE_WIRED_HEADSET -> CallAudioRoute.WIRED_HEADSET
            CallEndpoint.TYPE_SPEAKER -> CallAudioRoute.SPEAKER
            CallEndpoint.TYPE_EARPIECE -> CallAudioRoute.EARPIECE
            else -> null
        }
        if (mapped != null) {
            CallSessionCoordinator.onTelecomAudioRouteChanged(appContext, mapped)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onMuteStateChanged(isMuted: Boolean) {
        if (isMuted != lastKnownMuted) {
            lastKnownMuted = isMuted
            CallSessionCoordinator.onTelecomMuteChanged(appContext, isMuted)
        }
    }
}
