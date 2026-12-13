package app.gvoicewv.call

import android.annotation.SuppressLint
import android.content.Context
import app.gvoicewv.notification.NotificationHelper
import app.gvoicewv.web.WebEngineHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-scoped coordinator unifying [CallAudioRouter], [CallForegroundService],
 * incoming-call notification alerts, and the active [WebEngineHost] call controls.
 * Holds only an `applicationContext`-backed [CallAudioRouter] so no [android.app.Activity] leaks.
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
        val isNewDefault = callerTitle.isBlank() || callerTitle.equals(DEFAULT_INCOMING_TITLE, ignoreCase = true)
        val resolvedTitle = when {
            !isNewDefault -> callerTitle.trim()
            existing != null && existing.callerTitle.isNotBlank() -> existing.callerTitle
            else -> DEFAULT_INCOMING_TITLE
        }
        val resolvedSubtitle = callerSubtitle.trim().ifBlank { existing?.callerSubtitle.orEmpty() }
        _state.value = current.copy(
            incomingCall = IncomingCallInfo(
                callerTitle = resolvedTitle,
                callerSubtitle = resolvedSubtitle,
            ),
            accountId = accountId,
            accountLabel = accountLabel,
        )
        if (!isAppForeground) {
            NotificationHelper.showIncomingCallNotification(
                context = appContext,
                callerTitle = resolvedTitle,
                callerSubtitle = resolvedSubtitle,
                accountLabel = accountLabel,
            )
        }
    }

    fun onIncomingCallEnded(context: Context, accountId: String? = null) {
        val appContext = context.applicationContext
        val current = _state.value
        if (accountId != null && current.accountId != null && current.accountId != accountId) return
        activeIncomingWebTag = null
        if (current.incomingCall != null) {
            _state.value = current.copy(incomingCall = null, accountId = null, accountLabel = null)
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

    fun declineIncomingCall(context: Context) {
        val accountId = _state.value.accountId
        onIncomingCallEnded(context, accountId)
        WebEngineHost.declineIncomingCall(accountId)
    }

    fun answerIncomingCall(context: Context) {
        val accountId = _state.value.accountId
        dismissIncomingCallNotification(context)
        WebEngineHost.answerIncomingCall(accountId)
    }

    fun onCallStarted(context: Context, accountId: String, accountLabel: String?) {
        val appContext = context.applicationContext
        activeIncomingWebTag = null
        activeCallerName = _state.value.incomingCall
            ?.callerTitle
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals(DEFAULT_INCOMING_TITLE, ignoreCase = true) }
        _state.value = _state.value.copy(
            incomingCall = null,
            activeCallerName = activeCallerName,
            accountId = accountId,
            accountLabel = accountLabel,
        )
        NotificationHelper.cancelIncomingCallNotification(appContext)
        val router = getOrCreateRouter(appContext)
        router.startCall()
        CallForegroundService.start(appContext)
    }

    fun onCallEnded(context: Context, accountId: String? = null) {
        val appContext = context.applicationContext
        val current = _state.value
        if (accountId != null && current.accountId != null && current.accountId != accountId) return
        activeCallerName = null
        audioRouter?.stopCall()
        _state.value = CallUiState(
            isCallActive = false,
            incomingCall = current.incomingCall,
            activeCallerName = null,
        )
        CallForegroundService.stop(appContext)
    }

    fun toggleSpeaker(context: Context) {
        val appContext = context.applicationContext
        val router = audioRouter ?: return
        router.toggleSpeaker()
        if (_state.value.isCallActive) {
            CallForegroundService.updateNotification(appContext)
        }
    }

    fun selectRoute(context: Context, route: CallAudioRoute) {
        val appContext = context.applicationContext
        val router = audioRouter ?: return
        router.selectRoute(route)
        if (_state.value.isCallActive) {
            CallForegroundService.updateNotification(appContext)
        }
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
        val current = _state.value
        _state.value = CallUiState(
            isCallActive = false,
            incomingCall = current.incomingCall,
            activeCallerName = null,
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
            )
            _state.value = merged
            if (prevState.isCallActive && merged.isCallActive) {
                NotificationHelper.updateActiveCallNotification(appContext, merged)
            }
        }.also { audioRouter = it }
    }
}