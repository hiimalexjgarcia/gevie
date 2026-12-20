package app.gvoicewv.web

import android.content.Context
import android.content.MutableContextWrapper
import android.net.Uri
import android.webkit.ValueCallback
import androidx.activity.ComponentActivity
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import app.gvoicewv.account.Account
import app.gvoicewv.download.DownloadEvent

/**
 * Bundle of Activity-backed callbacks every [SystemWebViewEngine] needs. A single Activity hosts
 * all account sessions, so the same callbacks are shared across engines.
 */
class EngineCallbacks(
    val onRequestNotificationPermission: () -> Unit,
    val onShowFileChooser: (ValueCallback<Array<Uri>>, FileChooserSpec) -> Boolean,
    val onDownloadEvent: (DownloadEvent) -> Unit,
    val onRequestAudioPermissions: () -> Unit,
)

/**
 * Owns one [SystemWebViewEngine] per account, each on its own isolated WebKit [Profile],
 * and tracks which account is active. Switching accounts is an in-memory reparent of the already
 * loaded WebView, so there is no reload and every account keeps its live session.
 *
 * The Activity is attached/detached through per-engine [MutableContextWrapper]s so no [Activity]
 * instance leaks when the Activity is destroyed while background hosting is active.
 */
internal class AccountSessionManager(private val appContext: Context) {

    private var activity: ComponentActivity? = null
    private var callbacks: EngineCallbacks? = null
    private var labels: Map<String, String> = emptyMap()
    private var activeId: String = Account.DEFAULT_ID

    private val wrappers = LinkedHashMap<String, MutableContextWrapper>()
    private val engines = LinkedHashMap<String, SystemWebViewEngine>()

    fun attach(activity: ComponentActivity, callbacks: EngineCallbacks, labels: Map<String, String>): SystemWebViewEngine {
        this.activity = activity
        this.callbacks = callbacks
        this.labels = labels
        val engine = engineFor(activeId)
        wrappers[activeId]?.baseContext = activity
        engine.moveWebViewToHost()
        loadIfBlank(engine)
        return engine
    }

    fun setAccountLabels(labels: Map<String, String>) {
        this.labels = labels
    }

    fun activeId(): String = activeId

    fun activeEngine(): SystemWebViewEngine = engines.getValue(activeId)

    /** Returns the loaded engine for [accountId], or the active engine when [accountId] is null. */
    fun existingEngine(accountId: String?): SystemWebViewEngine? =
        if (accountId != null) engines[accountId] else engines[activeId]

    fun isAccountForeground(accountId: String?): Boolean =
        activity != null &&
            (accountId == null || accountId == activeId) &&
            (engines[activeId]?.isForeground() == true)

    fun resolveNotificationConversationUrl(
        accountId: String?,
        notifKey: String?,
        onResult: (String?) -> Unit,
    ) {
        if (isAccountForeground(accountId)) {
            onResult(null)
            return
        }
        val engine = existingEngine(accountId)
        if (engine == null) {
            onResult(null)
            return
        }
        engine.resolveNotificationConversationUrl(notifKey, onResult)
    }

    /** Switches the active account, creating and loading its engine on first use. */
    fun switchTo(accountId: String): SystemWebViewEngine {
        val previousId = activeId
        activeId = accountId
        val engine = engineFor(accountId)
        activity?.let { wrappers[accountId]?.baseContext = it }
        // Move the previously active engine out of the way but keep it "visible" so it syncs.
        if (previousId != accountId) {
            engines[previousId]?.let { prev ->
                if (!prev.moveWebViewToBackgroundWindow()) {
                    // No overlay permission: park a 1px WebView in the host so it stays live.
                    prev.parkInHostView()
                }
                prev.setAppForeground(false)
            }
        }
        engine.moveWebViewToHost()
        engine.setAppForeground(true)
        loadIfBlank(engine)
        return engine
    }

    private fun loadIfBlank(engine: SystemWebViewEngine) {
        if (!engine.hasActivePage()) {
            engine.loadUrl(OriginPolicy.VOICE_HOME_URL)
        }
    }

    private fun engineFor(accountId: String): SystemWebViewEngine {
        engines[accountId]?.let { return it }
        val cb = callbacks ?: error("AccountSessionManager.attach must be called before creating engines")
        val host = activity ?: appContext
        val wrapper = MutableContextWrapper(host)
        wrappers[accountId] = wrapper
        val engine = SystemWebViewEngine(
            context = wrapper,
            profileName = Account.profileNameFor(accountId),
            accountLabel = labels[accountId] ?: accountId,
            accountId = accountId,
            onRequestNotificationPermission = cb.onRequestNotificationPermission,
            onShowFileChooser = cb.onShowFileChooser,
            onDownloadEvent = cb.onDownloadEvent,
            onRequestAudioPermissions = cb.onRequestAudioPermissions,
        )
        engines[accountId] = engine
        return engine
    }

    fun moveActiveToHost() {
        activeEngine().moveWebViewToHost()
    }

    /** Moves every loaded engine into a background overlay window (used when the app is backgrounded). */
    fun moveAllToBackgroundWindow(): Boolean {
        var ok = true
        var any = false
        for (engine in engines.values) {
            any = true
            if (!engine.moveWebViewToBackgroundWindow()) {
                // No overlay permission: park in host so it stays "visible".
                engine.parkInHostView()
                ok = false
            }
        }
        return if (any) ok else false
    }

    /** Moves non-active engines into overlay windows so they keep syncing while another account is shown. */
    fun moveInactiveToBackgroundWindow() {
        for ((id, engine) in engines) {
            if (id == activeId) continue
            if (!engine.moveWebViewToBackgroundWindow()) {
                engine.parkInHostView()
            }
        }
    }

    /** Applies foreground state: only the active engine is "foreground" when the app is foregrounded. */
    fun setAppForeground(appIsForeground: Boolean) {
        for ((id, engine) in engines) {
            engine.setAppForeground(appIsForeground && id == activeId)
        }
    }

    /**
     * Detaches the Activity. When [keepAliveInBackground] is set, every account session is moved
     * into its own background overlay window so all accounts keep syncing; otherwise all engines
     * are destroyed.
     */
    fun detach(activity: ComponentActivity, keepAliveInBackground: Boolean) {
        if (activity !== this.activity) return
        for (wrapper in wrappers.values) {
            wrapper.baseContext = appContext
        }
        this.activity = null
        callbacks = null
        if (keepAliveInBackground) {
            for (engine in engines.values) {
                if (!engine.moveWebViewToBackgroundWindow()) {
                    engine.detachWebViewFromHost()
                }
            }
        } else {
            destroyAll()
        }
    }

    /** Stops background hosting for every session, releasing engines once no Activity remains. */
    fun stopBackgroundHosting() {
        for (engine in engines.values) {
            engine.detachWebViewFromBackgroundWindow()
        }
        if (activity == null) {
            destroyAll()
        }
    }

    /** Flushes every account's cookies so all sessions persist across process death. */
    fun flushAllCookies() {
        for (engine in engines.values) {
            engine.flushCookies()
        }
    }

    /**
     * Drops an account's engine and deletes its isolated WebKit profile (cookie jar + storage).
     * If the removed account was active, the default account becomes active and is re-hosted.
     */
    fun removeAccount(accountId: String) {
        if (accountId == Account.DEFAULT_ID) return
        engines.remove(accountId)?.destroy()
        wrappers.remove(accountId)
        if (activeId == accountId) {
            activeId = Account.DEFAULT_ID
            val fallback = engineFor(Account.DEFAULT_ID)
            activity?.let { wrappers[Account.DEFAULT_ID]?.baseContext = it }
            fallback.moveWebViewToHost()
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching {
                ProfileStore.getInstance().deleteProfile(Account.profileNameFor(accountId))
            }
        }
    }

    private fun destroyAll() {
        for (engine in engines.values) {
            engine.destroy()
        }
        engines.clear()
        wrappers.clear()
        activity = null
        callbacks = null
    }
}