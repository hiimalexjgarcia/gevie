package app.gvoicewv.call

import android.annotation.SuppressLint
import android.content.Context
import android.telecom.DisconnectCause
import app.gvoicewv.notification.NotificationHelper
import app.gvoicewv.web.WebEngineHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-scoped coordinator unifying [CallAudioRouter], [CallForegroundService],
 * [GVoiceTelecomManager], [CallMediaButtonController], incoming-call notification alerts,
 * and the active [WebEngineHost] call controls.
 * Holds only `applicationContext`-backed components so no [android.app.Activity] leaks.
 *
 * Only one call is ever active at a time. The coordinator records which account owns the
 * active/ringing call and, when another account rings while one is busy, auto-declines the new
 * incoming call so two accounts never fight over audio routing.
 */
@SuppressLint("StaticFieldLeak")
object CallSessionCoordinator {
    private const val DEFAULT_INCOMING_TITLE = "Incoming call"

    private val _state = MutableStateFlow(CallUiState())
    val state: StateFlow<CallUiState> = _state.asStateFlow()

    private var audioRouter: CallAudioRouter? = null
    private var mediaButtonController: CallMediaButtonController? = null
    private var isAppForeground: Boolean = true
    private var activeIncomingWebTag: String? = null
    private var activeCallerName: String? = null

    fun setAppForeground(isForeground: Boolean) {
        isAppForeground = isForeground
    }

    fun onIncomingCallStarted(
        context: Context,
        accountId: String,
        accountLabel: String?,
        callerTitle: String,
        callerSubtitle: String,
        webNotifTag: String? = null,
        decline: () -> Unit = {},
    ) {
        val appContext = context.applicationContext
        val current = _state.value
        if (CallBusyPolicy.shouldAutoDecline(
                isCallActive = current.isCallActive,
                hasIncomingCall = current.incomingCall != null,
                currentAccountId = current.accountId,
                incomingAccountId = accountId,
            )
        ) {
            // Another account is already on a call — decline this one so audio stays with the
            // account that got there first.
            decline()
            return
        }

        if (!webNotifTag.isNullOrBlank()) {
            activeIncomingWebTag = webNotifTag
        }
        val existing = current.incomingCall
        val isNewIncoming = existing == null
        val isNewDefault = callerTitle.isBlank() || callerTitle.equals(DEFAULT_INCOMING_TITLE, ignoreCase = true)
        val resolvedTitle = when {
            !isNewDefault -> callerTitle.trim()
            existing != null && existing.callerTitle.isNotBlank() -> existing.callerTitle
            else -> DEFAULT_INCOMING_TITLE
        }
        val resolvedSubtitle = callerSubtitle.trim().ifBlank { existing?.callerSubtitle.orEmpty() }
        val ringSilenced = if (isNewIncoming) false else current.isRingSilenced

        val telecomManaged = if (isNewIncoming) {
            GVoiceTelecomManager.reportIncomingCall(
                context = appContext,
                accountId = accountId,
                callerTitle = resolvedTitle,
                callerNumber = extractDialablePhoneNumber(resolvedTitle, resolvedSubtitle),
            )
        } else {
            current.isTelecomManaged
        }

        _state.value = current.copy(
            incomingCall = IncomingCallInfo(
                callerTitle = resolvedTitle,
                callerSubtitle = resolvedSubtitle,
            ),
            accountId = accountId,
            accountLabel = accountLabel,
            isRingSilenced = ringSilenced,
            isTelecomManaged = telecomManaged,
        )

        if (isNewIncoming) {
            getOrCreateMediaController(appContext).startRingingMonitor(
                onSilenceRing = { silenceIncomingRing(appContext) },
                onAnswer = { answerIncomingCallFromMedia(appContext) },
                onDecline = { declineIncomingCall(appContext) },
            )
        }

        if (!isAppForeground) {
            NotificationHelper.showIncomingCallNotification(
                context = appContext,
                callerTitle = resolvedTitle,
                callerSubtitle = resolvedSubtitle,
                accountLabel = accountLabel,
                silenced = ringSilenced,
                accountId = accountId,
            )
        }
    }

    fun onIncomingCallEnded(context: Context, accountId: String? = null) {
        val appContext = context.applicationContext
        val current = _state.value
        if (accountId != null && current.accountId != null && current.accountId != accountId) return
        activeIncomingWebTag = null
        if (!current.isCallActive) {
            mediaButtonController?.stop()
            GVoiceTelecomManager.markCallDisconnected(DisconnectCause.MISSED)
        }
        if (current.incomingCall != null || current.isRingSilenced) {
            _state.value = current.copy(
                incomingCall = null,
                isRingSilenced = false,
                accountId = if (current.isCallActive) current.accountId else null,
                accountLabel = if (current.isCallActive) current.accountLabel else null,
                isTelecomManaged = if (current.isCallActive) current.isTelecomManaged else false,
            )
        }
        NotificationHelper.cancelIncomingCallNotification(appContext)
    }

    fun onWebNotificationClosed(context: Context, tag: String?) {
        if (!tag.isNullOrBlank() && tag == activeIncomingWebTag) {
            onIncomingCallEnded(context)
        }
    }

    fun dismissIncomingCallNotification(context: Context) {
        NotificationHelper.cancelIncomingCallNotification(context.applicationContext)
    }

    fun silenceIncomingRing(context: Context) {
        val appContext = context.applicationContext
        val current = _state.value
        val incoming = current.incomingCall ?: return
        if (current.isRingSilenced) return

        mediaButtonController?.stopRingingVolumeIntercept()
        _state.value = current.copy(isRingSilenced = true)
        if (!isAppForeground) {
            NotificationHelper.showIncomingCallNotification(
                context = appContext,
                callerTitle = incoming.callerTitle,
                callerSubtitle = incoming.callerSubtitle,
                accountLabel = current.accountLabel,
                silenced = true,
                accountId = current.accountId,
            )
        }
    }

    fun declineIncomingCall(context: Context) {
        val appContext = context.applicationContext
        val accountId = _state.value.accountId
        GVoiceTelecomManager.markCallDisconnected(DisconnectCause.REJECTED)
        onIncomingCallEnded(appContext, accountId)
        WebEngineHost.declineIncomingCall(accountId)
    }

    fun answerIncomingCall(context: Context) {
        val appContext = context.applicationContext
        val accountId = _state.value.accountId
        dismissIncomingCallNotification(appContext)
        GVoiceTelecomManager.markCallActive()
        WebEngineHost.answerIncomingCall(accountId)
    }

    internal fun answerIncomingCallFromTelecom(context: Context) {
        val appContext = context.applicationContext
        val accountId = _state.value.accountId
        dismissIncomingCallNotification(appContext)
        WebEngineHost.answerIncomingCall(accountId)
    }

    private fun answerIncomingCallFromMedia(context: Context) {
        answerIncomingCall(context)
    }

    internal fun onTelecomShowIncomingUi(context: Context) {
        val appContext = context.applicationContext
        val current = _state.value
        val incoming = current.incomingCall ?: return
        if (!isAppForeground) {
            NotificationHelper.showIncomingCallNotification(
                context = appContext,
                callerTitle = incoming.callerTitle,
                callerSubtitle = incoming.callerSubtitle,
                accountLabel = current.accountLabel,
                silenced = current.isRingSilenced,
                accountId = current.accountId,
            )
        }
    }

    internal fun onTelecomConnectionUnavailable(context: Context) {
        val current = _state.value
        if (current.isTelecomManaged) {
            _state.value = current.copy(isTelecomManaged = false)
            if (current.isCallActive) {
                CallForegroundService.updateNotification(context.applicationContext)
            }
        }
    }

    fun onCallStarted(context: Context, accountId: String, accountLabel: String?) {
        val appContext = context.applicationContext
        VoicemailAudioCoordinator.stopIfPlaying(appContext)
        activeIncomingWebTag = null
        val prev = _state.value
        activeCallerName = prev.incomingCall
            ?.callerTitle
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals(DEFAULT_INCOMING_TITLE, ignoreCase = true) }

        val telecomManaged = if (GVoiceTelecomManager.hasActiveConnection()) {
            GVoiceTelecomManager.markCallActive()
            true
        } else {
            GVoiceTelecomManager.reportOutgoingCall(
                context = appContext,
                accountId = accountId,
                callerTitle = activeCallerName,
                callerNumber = extractDialablePhoneNumber(activeCallerName, prev.incomingCall?.callerSubtitle),
            )
        }

        _state.value = prev.copy(
            incomingCall = null,
            activeCallerName = activeCallerName,
            accountId = accountId,
            accountLabel = accountLabel,
            isMuted = false,
            isRingSilenced = false,
            isTelecomManaged = telecomManaged,
        )
        NotificationHelper.cancelIncomingCallNotification(appContext)
        val router = getOrCreateRouter(appContext)
        router.startCall()
        getOrCreateMediaController(appContext).startActiveCallMonitor(
            onToggleMute = { toggleMute(appContext) },
            onEndCall = { requestEndCall(appContext) },
        )
        CallForegroundService.start(appContext)
    }

    fun onCallEnded(context: Context, accountId: String? = null) {
        val appContext = context.applicationContext
        val current = _state.value
        if (accountId != null && current.accountId != null && current.accountId != accountId) return
        activeCallerName = null
        audioRouter?.stopCall()
        mediaButtonController?.stop()
        GVoiceTelecomManager.markCallDisconnected(DisconnectCause.LOCAL)
        _state.value = CallUiState(
            isCallActive = false,
            incomingCall = current.incomingCall,
            activeCallerName = null,
            isMuted = false,
            isRingSilenced = current.isRingSilenced,
            isTelecomManaged = false,
        )
        CallForegroundService.stop(appContext)
    }

    fun toggleSpeaker(context: Context) {
        val appContext = context.applicationContext
        val router = audioRouter ?: return
        router.toggleSpeaker()
        val updatedState = _state.value
        if (updatedState.isCallActive) {
            if (updatedState.isTelecomManaged) {
                GVoiceTelecomManager.requestAudioRoute(appContext, updatedState.activeRoute)
            }
            CallForegroundService.updateNotification(appContext)
        }
    }

    fun selectRoute(context: Context, route: CallAudioRoute) {
        val appContext = context.applicationContext
        val router = audioRouter ?: return
        router.selectRoute(route)
        val updatedState = _state.value
        if (updatedState.isCallActive) {
            if (updatedState.isTelecomManaged) {
                GVoiceTelecomManager.requestAudioRoute(appContext, updatedState.activeRoute)
            }
            CallForegroundService.updateNotification(appContext)
        }
    }

    fun toggleMute(context: Context) {
        setCallMuted(context, !_state.value.isMuted)
    }

    fun setCallMuted(context: Context, muted: Boolean, notifyTelecom: Boolean = true) {
        val appContext = context.applicationContext
        val current = _state.value
        if (!current.isCallActive) return
        audioRouter?.setMicrophoneMute(muted)
        WebEngineHost.setCallMuted(current.accountId, muted)
        if (notifyTelecom && current.isTelecomManaged) {
            GVoiceTelecomManager.setMuted(muted)
        }
        val updated = _state.value.copy(isMuted = muted)
        _state.value = updated
        NotificationHelper.updateActiveCallNotification(appContext, updated)
        CallForegroundService.updateNotification(appContext)
    }

    fun onWebMuteStateChanged(context: Context, accountId: String, muted: Boolean) {
        val appContext = context.applicationContext
        val current = _state.value
        if (!current.isCallActive) return
        if (current.accountId != null && current.accountId != accountId) return
        if (current.isMuted == muted) return
        audioRouter?.setMicrophoneMute(muted)
        if (current.isTelecomManaged) {
            GVoiceTelecomManager.setMuted(muted)
        }
        val updated = current.copy(isMuted = muted)
        _state.value = updated
        NotificationHelper.updateActiveCallNotification(appContext, updated)
    }

    fun onOutgoingCallerUpdated(context: Context, accountId: String, callerTitle: String) {
        val appContext = context.applicationContext
        val current = _state.value
        if (!current.isCallActive) return
        if (current.accountId != null && current.accountId != accountId) return
        val clean = callerTitle.trim()
        if (clean.isEmpty() || clean.equals(DEFAULT_INCOMING_TITLE, ignoreCase = true)) return
        if (clean == current.activeCallerName) return
        activeCallerName = clean
        val updated = current.copy(activeCallerName = clean)
        _state.value = updated
        NotificationHelper.updateActiveCallNotification(appContext, updated)
    }

    internal fun onTelecomAudioRouteChanged(context: Context, route: CallAudioRoute) {
        val current = _state.value
        if (!current.isCallActive || current.activeRoute == route) return
        val router = audioRouter ?: return
        if (route in current.availableRoutes) {
            router.selectRoute(route)
            CallForegroundService.updateNotification(context.applicationContext)
        }
    }

    internal fun onTelecomMuteChanged(context: Context, muted: Boolean) {
        val current = _state.value
        if (!current.isCallActive || current.isMuted == muted) return
        setCallMuted(context, muted, notifyTelecom = false)
    }

    fun requestEndCall(context: Context) {
        val appContext = context.applicationContext
        val accountId = _state.value.accountId
        val end = { clicked: Boolean ->
            if (!clicked) {
                onCallEnded(appContext, accountId)
            }
        }
        WebEngineHost.requestEndActiveCall(accountId, end)
    }

    fun stopAudioOnly() {
        activeCallerName = null
        audioRouter?.stopCall()
        mediaButtonController?.stop()
        GVoiceTelecomManager.markCallDisconnected(DisconnectCause.LOCAL)
        val current = _state.value
        _state.value = CallUiState(
            isCallActive = false,
            incomingCall = current.incomingCall,
            activeCallerName = null,
            isMuted = false,
            isRingSilenced = current.isRingSilenced,
            isTelecomManaged = false,
        )
    }

    private fun getOrCreateRouter(appContext: Context): CallAudioRouter {
        val existing = audioRouter
        if (existing != null) return existing
        return CallAudioRouter(appContext) { updated ->
            val prevState = _state.value
            val resolvedActiveCaller = if (updated.isCallActive) activeCallerName else null
            val merged = updated.copy(
                incomingCall = prevState.incomingCall,
                activeCallerName = resolvedActiveCaller,
                accountId = prevState.accountId,
                accountLabel = prevState.accountLabel,
                isMuted = if (updated.isCallActive) prevState.isMuted else false,
                isRingSilenced = prevState.isRingSilenced,
                isTelecomManaged = prevState.isTelecomManaged,
            )
            _state.value = merged
            if (prevState.isCallActive && merged.isCallActive) {
                NotificationHelper.updateActiveCallNotification(appContext, merged)
            }
        }.also { audioRouter = it }
    }

    private fun getOrCreateMediaController(appContext: Context): CallMediaButtonController =
        mediaButtonController ?: CallMediaButtonController(appContext).also {
            mediaButtonController = it
        }
}
