package app.gvoicewv.web

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.ValueCallback
import androidx.activity.ComponentActivity
import app.gvoicewv.account.Account
import app.gvoicewv.download.DownloadEvent

/**
 * Process-scoped entry point to the app's single [AccountSessionManager]. One [SystemWebViewEngine]
 * runs per Google account (each on its own isolated WebKit profile); the manager decides which
 * account is active and keeps every session warm across Activity lifecycle changes.
 */
@SuppressLint("StaticFieldLeak")
object WebEngineHost {
    private var manager: AccountSessionManager? = null

    fun attach(
        activity: ComponentActivity,
        labels: Map<String, String>,
        onRequestNotificationPermission: () -> Unit,
        onShowFileChooser: (ValueCallback<Array<Uri>>, FileChooserSpec) -> Boolean,
        onDownloadEvent: (DownloadEvent) -> Unit,
        onRequestAudioPermissions: () -> Unit,
    ): SystemWebViewEngine {
        val current = manager ?: AccountSessionManager(activity.applicationContext).also { manager = it }
        return current.attach(
            activity = activity,
            callbacks = EngineCallbacks(
                onRequestNotificationPermission = onRequestNotificationPermission,
                onShowFileChooser = onShowFileChooser,
                onDownloadEvent = onDownloadEvent,
                onRequestAudioPermissions = onRequestAudioPermissions,
            ),
            labels = labels,
        )
    }

    fun setAccountLabels(labels: Map<String, String>) {
        manager?.setAccountLabels(labels)
    }

    fun activeId(): String = manager?.activeId() ?: Account.DEFAULT_ID

    /** Switches the active account and returns its already-loaded engine. */
    fun switchAccount(accountId: String): SystemWebViewEngine =
        manager?.switchTo(accountId) ?: error("WebEngineHost.attach must be called first")

    /** Routes active-call hangup to [accountId]'s engine, or the active engine when null. */
    fun requestEndActiveCall(accountId: String? = null, onResult: (Boolean) -> Unit) {
        val engine = manager?.existingEngine(accountId)
        if (engine != null) engine.requestEndActiveCall(onResult) else onResult(false)
    }

    /** Routes call answering to [accountId]'s engine, or the active engine when null. */
    fun answerIncomingCall(accountId: String? = null, onResult: (Boolean) -> Unit = {}) {
        val engine = manager?.existingEngine(accountId)
        if (engine != null) engine.answerIncomingCall(onResult) else onResult(false)
    }

    /** Routes call declining to [accountId]'s engine, or the active engine when null. */
    fun declineIncomingCall(accountId: String? = null, onResult: (Boolean) -> Unit = {}) {
        val engine = manager?.existingEngine(accountId)
        if (engine != null) engine.declineIncomingCall(onResult) else onResult(false)
    }

    fun detach(activity: ComponentActivity, keepAliveInBackground: Boolean) {
        manager?.detach(activity, keepAliveInBackground)
    }

    /** Moves every account session into a background overlay window so all accounts keep syncing. */
    fun moveAllToBackgroundWindow(): Boolean = manager?.moveAllToBackgroundWindow() ?: false

    /** Moves non-active sessions into overlay windows while the Activity is in the foreground. */
    fun moveInactiveToBackgroundWindow() {
        manager?.moveInactiveToBackgroundWindow()
    }

    fun setAppForeground(isForeground: Boolean) {
        manager?.setAppForeground(isForeground)
    }

    fun moveToHost() {
        manager?.moveActiveToHost()
    }

    /** Stops background hosting, releasing engines once no Activity remains attached. */
    fun stopBackgroundHosting() {
        manager?.stopBackgroundHosting()
    }

    /** Flushes cookies for every account session, not just the active one. */
    fun flushAllCookies() {
        manager?.flushAllCookies()
    }

    /** Destroys an account's engine and deletes its isolated WebKit profile. */
    fun removeAccount(accountId: String) {
        manager?.removeAccount(accountId)
    }
}