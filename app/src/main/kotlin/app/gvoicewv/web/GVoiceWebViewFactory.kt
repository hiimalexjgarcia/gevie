package app.gvoicewv.web

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.gvoicewv.call.CallBridgeAction
import app.gvoicewv.call.CallBridgeParser
import app.gvoicewv.call.CallSessionCoordinator
import app.gvoicewv.call.VoicemailAudioCoordinator
import app.gvoicewv.data.LayoutMode
import app.gvoicewv.data.ThemeMode
import app.gvoicewv.download.DownloadBridgeParser
import app.gvoicewv.download.DownloadEvent
import app.gvoicewv.download.MediaDownloadManager
import app.gvoicewv.notification.BridgeIncomingAction
import app.gvoicewv.notification.BubbleAvatarPolicy
import app.gvoicewv.notification.BubbleConversationStore
import app.gvoicewv.notification.NotificationBridgeParser
import app.gvoicewv.notification.NotificationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Default [WebEngineController] backed by Android System WebView + AndroidX WebKit.
 */
class SystemWebViewEngine(
    private val context: Context,
    private val profileName: String = Profile.DEFAULT_PROFILE_NAME,
    private val accountLabel: String = "",
    private val accountId: String = "",
    private val onRequestNotificationPermission: () -> Unit = {},
    private val onShowFileChooser: (ValueCallback<Array<Uri>>, FileChooserSpec) -> Boolean = { _, _ -> false },
    private val onDownloadEvent: (DownloadEvent) -> Unit = {},
    private val onRequestAudioPermissions: () -> Unit = {},
) : WebEngineController {

    private val appContext: Context = context.applicationContext
    private val _state = MutableStateFlow(WebEngineUiState())
    override val state: StateFlow<WebEngineUiState> = _state.asStateFlow()

    private val mediaDownloadManager = MediaDownloadManager(
        appContext = appContext,
        onEvent = { event -> onDownloadEvent(event) },
    )

    private val scripts = VoiceScriptController(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val urlResolveSeq = AtomicInteger(0)
    private val pendingUrlResolutions = mutableMapOf<String, Pair<(String?) -> Unit, Runnable>>()
    private val pendingPermissionRequests = mutableMapOf<String, JavaScriptReplyProxy>()
    private val audioPermissionGate = WebAudioPermissionGate(
        recordAudioGranted = { micPermissionGranted() },
        onRequestPermissions = { onRequestAudioPermissions() },
    )
    private var currentLayoutMode: LayoutMode? = null
    private var currentThemeMode: ThemeMode = ThemeMode.SYSTEM
    private var currentEffectiveDark: Boolean = VoiceWebScripts.isNightModeActive(context)
    private var currentHighContrast: Boolean = false
    private var isAppForeground: Boolean = true
    private var hasRequestedLoad: Boolean = false
    private var isDestroyed = false

    private val externalIntents = ExternalIntentDispatcher(context)

    private val downloadRouter by lazy {
        WebViewDownloadRouter(
            isVoiceActive = ::isOnVoiceOrigin,
            exportBlob = { url, suggestedName, mimeType ->
                webView.evaluateJavascript(buildBlobExportJs(url, suggestedName, mimeType), null)
            },
            downloadManager = mediaDownloadManager,
        )
    }

    val webView: WebView = createConfiguredWebView()

    /**
     * Stable container returned to Compose. The WebView is temporarily moved out of this
     * container into [backgroundWindow] when the Activity is stopped, then moved back when the
     * Activity starts again.
     */
    val hostView: FrameLayout = FrameLayout(context).apply {
        addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private val backgroundWindow = BackgroundWebViewWindow(appContext)

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(): WebView {
        val view = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(if (currentEffectiveDark) VoiceWebScripts.DARK_WEBVIEW_BG_COLOR else Color.WHITE)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = true
                setSupportMultipleWindows(true)
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }

            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
                WebSettingsCompat.setWebAuthenticationSupport(
                    settings,
                    WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP,
                )
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
            }
            scripts.applyDarkSettings(settings, currentEffectiveDark)

            webViewClient = GVoiceWebViewClient(
                updateState = { transform -> _state.update(transform) },
                openExternalBrowser = externalIntents::openInExternalBrowser,
                dispatchSystemIntent = externalIntents::dispatchSystemScheme,
                flushCookies = ::flushCookies,
                onVoicePageFinished = { targetView ->
                    if (!isDestroyed) {
                        scripts.reapplyOnVoicePageFinished(
                            webView = targetView,
                            themeMode = currentThemeMode,
                            effectiveDark = currentEffectiveDark,
                            layoutMode = currentLayoutMode,
                            notifPerm = NotificationHelper.jsPermissionState(appContext),
                            micPerm = micPermissionJsState(),
                            isAppForeground = isAppForeground,
                            highContrast = currentHighContrast,
                        )
                    }
                },
            )
            webChromeClient = GVoiceChromeClient(
                updateState = { transform -> _state.update(transform) },
                onNavigateInApp = ::loadUrl,
                onOpenExternalBrowser = externalIntents::openInExternalBrowser,
                onDispatchSystemIntent = externalIntents::dispatchSystemScheme,
                computeCanGoBack = GVoiceWebViewClient.Companion::computeCanGoBack,
                onShowFileChooser = onShowFileChooser,
                onAudioPermissionRequest = ::handleWebAudioPermissionRequest,
                onAudioPermissionRequestCanceled = ::handleWebAudioPermissionRequestCanceled,
            )

            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                handleWebViewDownload(url, userAgent, contentDisposition, mimeType)
            }
        }

        scripts.installInitial(
            webView = view,
            themeMode = currentThemeMode,
            effectiveDark = currentEffectiveDark,
            notifPerm = NotificationHelper.jsPermissionState(appContext),
            micPerm = micPermissionJsState(),
            isAppForeground = isAppForeground,
            highContrast = currentHighContrast,
        )
        registerVoiceBridge(view, JS_BRIDGE_NAME, ::onBridgePostMessage)
        registerVoiceBridge(view, JS_DOWNLOAD_BRIDGE_NAME) { payload, _ -> onDownloadBridgePostMessage(payload) }
        registerVoiceBridge(view, JS_CALL_BRIDGE_NAME) { payload, _ -> onCallBridgePostMessage(payload) }
        registerVoiceBridge(view, JS_VOICEMAIL_AUDIO_BRIDGE_NAME) { payload, _ -> onVoicemailAudioBridgePostMessage(payload) }

        bindProfile(view)
        cookieManager().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }

        return view
    }

    override fun loadUrl(url: String) {
        if (isDestroyed) return
        val dest = OriginPolicy.classify(url)
        if (dest != OriginPolicy.Destination.VOICE_APP &&
            dest != OriginPolicy.Destination.AUTH_OR_INFRA
        ) {
            return
        }
        hasRequestedLoad = true
        _state.update { it.copy(pageError = null, isLoading = true, currentUrl = url) }
        webView.loadUrl(url)
    }

    override fun reload() {
        if (isDestroyed) return
        hasRequestedLoad = true
        _state.update { it.copy(pageError = null, isLoading = true) }
        if (webView.url.isNullOrBlank()) {
            webView.loadUrl(_state.value.currentUrl)
        } else {
            webView.reload()
        }
    }

    fun hasActivePage(): Boolean =
        isWebPageActive(
            isDestroyed = isDestroyed,
            hasRequestedLoad = hasRequestedLoad,
            currentUrl = webView.url,
        )

    override fun goBack(): Boolean {
        if (isDestroyed || !GVoiceWebViewClient.computeCanGoBack(webView)) return false
        webView.goBack()
        return true
    }

    override fun setLayoutMode(mode: LayoutMode) {
        val previousMode = currentLayoutMode
        if (isDestroyed || previousMode == mode) return
        currentLayoutMode = mode

        when (mode) {
            LayoutMode.MOBILE_OPTIMIZED -> scripts.enableMobileLayout(webView, applyToLivePage = isOnVoiceOrigin())

            LayoutMode.DESKTOP_WIDE -> {
                scripts.disableMobileLayout(webView, applyToLivePage = isOnVoiceOrigin())
                if (previousMode != null) {
                    reload()
                }
            }
        }
    }

    override fun setTheme(themeMode: ThemeMode, effectiveDark: Boolean) {
        if (isDestroyed) return
        val changed = currentThemeMode != themeMode || currentEffectiveDark != effectiveDark
        currentThemeMode = themeMode
        currentEffectiveDark = effectiveDark

        webView.setBackgroundColor(if (effectiveDark) VoiceWebScripts.DARK_WEBVIEW_BG_COLOR else Color.WHITE)
        scripts.applyDarkSettings(webView.settings, effectiveDark)

        if (changed) {
            scripts.updateTheme(webView, themeMode, effectiveDark, currentHighContrast)
        }
        evaluateOnVoice(VoiceWebScripts.buildThemeApplyJsCall(themeMode, effectiveDark))
    }

    fun setHighContrast(enabled: Boolean) {
        if (isDestroyed) return
        val changed = currentHighContrast != enabled
        currentHighContrast = enabled
        if (changed) {
            scripts.setHighContrast(
                webView = webView,
                enabled = enabled,
                themeMode = currentThemeMode,
                effectiveDark = currentEffectiveDark,
                applyToLivePage = isOnVoiceOrigin(),
            )
        }
    }

    override fun dismissAuthBlockedBanner() {
        _state.update { it.copy(authBlockedMessage = null) }
    }

    override fun flushCookies() {
        runCatching { cookieManager().flush() }
    }

    /**
     * Binds this engine's [WebView] to [profileName] so the session gets an isolated cookie
     * jar and storage. On engines without multi-profile support the WebView stays on the
     * process-wide default profile, matching the single-account behavior.
     */
    private fun bindProfile(targetView: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(targetView, profileName)
        }
    }

    private fun cookieManager(): CookieManager =
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getOrCreateProfile(profileName).getCookieManager()
        } else {
            CookieManager.getInstance()
        }

    /**
     * Moves the WebView back into the Activity container as the active (full-size) view.
     * Safe to call when the WebView was never moved out.
     */
    fun moveWebViewToHost() {
        if (isDestroyed) return
        backgroundWindow.detach(webView)
        webView.alpha = 1f
        if (webView.parent !== hostView) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            hostView.addView(
                webView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        } else {
            // Already in hostView but may be parked tiny; ensure full-size and on top.
            val lp = webView.layoutParams as? FrameLayout.LayoutParams
            if (lp == null || lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                webView.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            webView.bringToFront()
        }
    }

    /**
     * Keeps the WebView attached to the Activity host view but tiny (1px) so Chromium treats it
     * as visible. Used as a fallback when overlay permission is unavailable, so non-active accounts
     * can keep syncing while another account is shown.
     */
    fun parkInHostView() {
        if (isDestroyed) return
        backgroundWindow.detach(webView)
        val onePx = 1
        if (webView.parent !== hostView) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            hostView.addView(
                webView,
                FrameLayout.LayoutParams(onePx, onePx),
            )
        } else {
            webView.layoutParams = FrameLayout.LayoutParams(onePx, onePx)
        }
        webView.alpha = 0.01f
    }

    /**
     * Moves the WebView into the small overlay window so Chromium keeps the page visible while
     * the Activity is stopped. Returns `false` when overlay permission has not been granted.
     */
    fun moveWebViewToBackgroundWindow(): Boolean {
        if (isDestroyed) return false
        if (backgroundWindow.isAttached) return true
        return backgroundWindow.attach(webView)
    }

    fun detachWebViewFromBackgroundWindow() {
        backgroundWindow.detach(webView)
    }

    fun detachWebViewFromHost() {
        if (webView.parent === hostView) {
            hostView.removeView(webView)
        }
    }

    override fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        pendingPermissionRequests.clear()
        val pendingCallbacks = pendingUrlResolutions.values.toList()
        pendingUrlResolutions.clear()
        pendingCallbacks.forEach { (cb, timeout) ->
            mainHandler.removeCallbacks(timeout)
            cb(null)
        }
        denyAndClearAudioPermissionRequests()
        CallSessionCoordinator.onIncomingCallEnded(appContext, accountId)
        CallSessionCoordinator.onCallEnded(appContext, accountId)
        VoicemailAudioCoordinator.stopIfPlaying(appContext)
        mediaDownloadManager.close()
        scripts.clear()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.removeWebMessageListener(webView, JS_BRIDGE_NAME)
            WebViewCompat.removeWebMessageListener(webView, JS_DOWNLOAD_BRIDGE_NAME)
            WebViewCompat.removeWebMessageListener(webView, JS_CALL_BRIDGE_NAME)
            WebViewCompat.removeWebMessageListener(webView, JS_VOICEMAIL_AUDIO_BRIDGE_NAME)
        }
        backgroundWindow.detach(webView)
        (webView.parent as? ViewGroup)?.removeView(webView)
        (hostView.parent as? ViewGroup)?.removeView(hostView)
        webView.stopLoading()
        webView.setDownloadListener(null)
        webView.webChromeClient = null
        webView.destroy()
    }

    fun onAudioPermissionsResult(recordAudioGranted: Boolean) {
        if (isDestroyed) {
            audioPermissionGate.denyAll()
            return
        }
        audioPermissionGate.resolvePending(recordAudioGranted)
        syncMicrophonePermission()
    }

    fun requestEndActiveCall(onResult: (Boolean) -> Unit) {
        evaluateVoiceBooleanJs("window.__gvoiceWvEndActiveCall?.();", onResult)
    }

    fun answerIncomingCall(onResult: (Boolean) -> Unit = {}) {
        evaluateVoiceBooleanJs("window.__gvoiceWvAnswerIncomingCall?.();", onResult)
    }

    fun declineIncomingCall(onResult: (Boolean) -> Unit = {}) {
        evaluateVoiceBooleanJs("window.__gvoiceWvDeclineIncomingCall?.();", onResult)
    }

    fun setCallMuted(muted: Boolean, onResult: (Boolean) -> Unit = {}) {
        evaluateVoiceBooleanJs("window.__gvoiceWvSetMuted?.($muted);", onResult)
    }

    private fun evaluateVoiceBooleanJs(expression: String, onResult: (Boolean) -> Unit) {
        val dispatched = evaluateOnVoice(expression) { result ->
            onResult(result == "true")
        }
        if (!dispatched) {
            onResult(false)
        }
    }

    /**
     * Syncs native Activity foreground/background state into the embedded WebView so
     * `document.hasFocus()` and window `focus`/`blur` events stay accurate for incoming
     * call notifications.
     */
    fun isForeground(): Boolean = isAppForeground

    fun setAppForeground(isForeground: Boolean) {
        if (isDestroyed) return
        isAppForeground = isForeground
        updateNotificationPolyfillScript()
        evaluateOnVoice("window.__gvoiceWvSetAppForeground?.($isForeground);")
    }

    fun syncNotificationPermission() {
        if (isDestroyed) return
        val permState = NotificationHelper.jsPermissionState(appContext)
        updateNotificationPolyfillScript()
        if (pendingPermissionRequests.isNotEmpty()) {
            val pending = pendingPermissionRequests.toMap()
            pendingPermissionRequests.clear()
            pending.forEach { (reqId, proxy) ->
                replyPermission(proxy, reqId, permState)
            }
        }
        evaluateOnVoice("window.__gvoiceWvSetNotificationPermission?.(\"$permState\");")
    }

    /**
     * Pushes Android's `RECORD_AUDIO` grant state into both the document-start
     * polyfill script and the live web app page so `navigator.permissions.query`
     * reflects `"granted"` once granted in the host app.
     */
    fun syncMicrophonePermission() {
        if (isDestroyed) return
        val micState = micPermissionJsState()
        updateNotificationPolyfillScript()
        evaluateOnVoice("window.__gvoiceWvSetMicrophonePermission?.(\"$micState\");")
    }

    fun handleNotificationOpen(notifKey: String?, categoryName: String?) {
        if (isDestroyed) return
        val fallbackUrl = NotificationBridgeParser.fallbackUrlFor(categoryName)
        if (notifKey.isNullOrBlank()) {
            loadUrl(fallbackUrl)
            return
        }
        val escapedKey = JSONObject.quote(notifKey)
        val dispatched = evaluateOnVoice("window.__gvoiceWvDispatchNotificationClick?.($escapedKey)") { result ->
            if (result != "true") {
                loadUrl(fallbackUrl)
            }
        }
        if (!dispatched) {
            loadUrl(fallbackUrl)
        }
    }

    fun resolveNotificationConversationUrl(notifKey: String?, onResult: (String?) -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { resolveNotificationConversationUrl(notifKey, onResult) }
            return
        }
        if (isDestroyed || notifKey.isNullOrBlank() || !isOnVoiceOrigin()) {
            onResult(null)
            return
        }
        val requestId = "resolve-${urlResolveSeq.incrementAndGet()}"
        val timeoutRunnable = Runnable {
            completeUrlResolution(requestId, null)
        }
        pendingUrlResolutions[requestId] = onResult to timeoutRunnable
        mainHandler.postDelayed(timeoutRunnable, URL_RESOLVE_TIMEOUT_MS)

        val quotedReqId = JSONObject.quote(requestId)
        val quotedKey = JSONObject.quote(notifKey)
        val dispatched = evaluateOnVoice("window.__gvoiceWvResolveNotificationUrl?.($quotedReqId, $quotedKey)") { result ->
            if (result == "false" || result == "null") {
                completeUrlResolution(requestId, null)
            }
        }
        if (!dispatched) {
            completeUrlResolution(requestId, null)
        }
    }

    private fun completeUrlResolution(requestId: String, url: String?) {
        val entry = pendingUrlResolutions.remove(requestId) ?: return
        mainHandler.removeCallbacks(entry.second)
        entry.first(url)
    }

    fun replyToNotification(notifKey: String?, replyText: String) {
        if (isDestroyed || replyText.isBlank()) return
        val escapedKey = JSONObject.quote(notifKey.orEmpty())
        val escapedReply = JSONObject.quote(replyText)
        evaluateOnVoice("window.__gvoiceWvReplyToNotification?.($escapedKey, $escapedReply);")
    }

    fun markNotificationRead(notifKey: String?) {
        if (isDestroyed || notifKey.isNullOrBlank()) return
        val escapedKey = JSONObject.quote(notifKey)
        evaluateOnVoice("window.__gvoiceWvMarkNotificationRead?.($escapedKey);")
    }

    fun closeWebNotification(notifKey: String?) {
        if (isDestroyed || notifKey.isNullOrBlank()) return
        val escapedKey = JSONObject.quote(notifKey)
        evaluateOnVoice("window.__gvoiceWvCloseNotification?.($escapedKey);")
    }

    fun prefillComposeText(text: String) {
        if (isDestroyed || text.isBlank()) return
        val escaped = JSONObject.quote(text)
        evaluateOnVoice("window.__gvoiceWvPrefillCompose?.($escaped);")
    }

    fun stageSharedMedia(filesJson: String) {
        if (isDestroyed || filesJson.isBlank()) return
        val escaped = JSONObject.quote(filesJson)
        evaluateOnVoice("window.__gvoiceWvAttachSharedFiles?.($escaped);")
    }

    private fun isOnVoiceOrigin(): Boolean =
        OriginPolicy.classify(webView.url ?: _state.value.currentUrl) == OriginPolicy.Destination.VOICE_APP

    private fun evaluateOnVoice(script: String, callback: ((String?) -> Unit)? = null): Boolean {
        if (isDestroyed || !isOnVoiceOrigin()) return false
        webView.evaluateJavascript(script, callback)
        return true
    }

    private fun updateNotificationPolyfillScript() {
        scripts.updateNotificationPolyfill(
            webView = webView,
            notifPerm = NotificationHelper.jsPermissionState(appContext),
            micPerm = micPermissionJsState(),
            isAppForeground = isAppForeground,
        )
    }

    private fun registerVoiceBridge(
        view: WebView,
        name: String,
        onPayload: (String, JavaScriptReplyProxy) -> Unit,
    ) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        WebViewCompat.addWebMessageListener(
            view,
            name,
            setOf(OriginPolicy.VOICE_ORIGIN),
        ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
            if (isDestroyed || !isMainFrame) return@addWebMessageListener
            if (OriginPolicy.classify(sourceOrigin.toString()) != OriginPolicy.Destination.VOICE_APP) {
                return@addWebMessageListener
            }
            val payload = message.data ?: return@addWebMessageListener
            onPayload(payload, replyProxy)
        }
    }

    private fun micPermissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun micPermissionJsState(): String =
        if (micPermissionGranted()) "granted" else "prompt"

    private fun onBridgePostMessage(
        payload: String,
        replyProxy: JavaScriptReplyProxy,
    ) {
        val action = NotificationBridgeParser.parse(payload) ?: return

        when (action) {
            is BridgeIncomingAction.ShowNotification -> {
                NotificationHelper.showWebNotification(
                    context = appContext,
                    action = action,
                    accountLabel = accountLabel,
                    accountId = accountId,
                    decline = { declineIncomingCall() },
                )
            }

            is BridgeIncomingAction.CloseNotification -> {
                val tagToCancel = BubbleConversationStore.onWebTagClosed(accountId, action.tag)
                if (tagToCancel != null && !BubbleConversationStore.shouldSuppressWebClose(accountId, tagToCancel)) {
                    NotificationHelper.cancelWebNotification(appContext, tagToCancel, accountId)
                }
                CallSessionCoordinator.onWebNotificationClosed(appContext, action.tag)
            }

            is BridgeIncomingAction.RequestPermission -> {
                if (NotificationHelper.canPostNotifications(appContext) ||
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                ) {
                    replyPermission(replyProxy, action.requestId, NotificationHelper.jsPermissionState(appContext))
                } else {
                    pendingPermissionRequests[action.requestId] = replyProxy
                    onRequestNotificationPermission()
                }
            }

            is BridgeIncomingAction.ResolvedNotificationUrl -> {
                val validUrl = action.url?.takeIf { BubbleAvatarPolicy.isValidVoiceConversationUrl(it) }
                mainHandler.post {
                    completeUrlResolution(action.requestId, validUrl)
                }
            }
        }
    }

    private fun onDownloadBridgePostMessage(payload: String) {
        val action = DownloadBridgeParser.parse(payload) ?: return
        mediaDownloadManager.handleBridgeAction(action)
    }

    private fun onCallBridgePostMessage(payload: String) {
        when (val action = CallBridgeParser.parse(payload)) {
            CallBridgeAction.CallStarted -> CallSessionCoordinator.onCallStarted(appContext, accountId, accountLabel)
            CallBridgeAction.CallEnded -> CallSessionCoordinator.onCallEnded(appContext, accountId)
            is CallBridgeAction.IncomingCallStarted -> {
                CallSessionCoordinator.onIncomingCallStarted(
                    context = appContext,
                    accountId = accountId,
                    accountLabel = accountLabel,
                    callerTitle = action.callerTitle,
                    callerSubtitle = action.callerSubtitle,
                    decline = { declineIncomingCall() },
                )
            }
            CallBridgeAction.IncomingCallEnded -> CallSessionCoordinator.onIncomingCallEnded(appContext, accountId)
            is CallBridgeAction.MuteStateChanged -> {
                CallSessionCoordinator.onWebMuteStateChanged(appContext, accountId, action.muted)
            }
            is CallBridgeAction.OutgoingCallerUpdated -> {
                CallSessionCoordinator.onOutgoingCallerUpdated(appContext, accountId, action.callerTitle)
            }
            null -> Unit
        }
    }

    private fun onVoicemailAudioBridgePostMessage(payload: String) {
        val fields = FlatJsonParser.parseObject(payload) ?: return
        when (fields["type"] as? String) {
            "playback_started" -> VoicemailAudioCoordinator.onPlaybackStarted(appContext)
            "playback_stopped" -> VoicemailAudioCoordinator.onPlaybackStopped(appContext)
        }
    }

    private fun handleWebAudioPermissionRequest(request: PermissionRequest) {
        if (isDestroyed) {
            runCatching { request.deny() }
            return
        }
        audioPermissionGate.onRequest(request)
    }

    private fun handleWebAudioPermissionRequestCanceled(request: PermissionRequest) {
        audioPermissionGate.onCanceled(request)
    }

    private fun denyAndClearAudioPermissionRequests() {
        audioPermissionGate.denyAll()
    }

    private fun handleWebViewDownload(
        rawUrl: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        if (isDestroyed) return
        downloadRouter.route(rawUrl, userAgent, contentDisposition, mimeType)
    }

    private fun replyPermission(
        replyProxy: JavaScriptReplyProxy,
        requestId: String,
        permState: String,
    ) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        val payload = JSONObject()
            .put("type", "permission")
            .put("requestId", requestId)
            .put("permission", permState)
            .toString()
        runCatching { replyProxy.postMessage(payload) }
    }

    companion object {
        private const val JS_BRIDGE_NAME = "GVoiceNativeBridge"
        private const val JS_DOWNLOAD_BRIDGE_NAME = "GVoiceDownloadBridge"
        private const val JS_CALL_BRIDGE_NAME = "GVoiceCallBridge"
        private const val JS_VOICEMAIL_AUDIO_BRIDGE_NAME = "GVoiceVoicemailAudioBridge"
        private const val URL_RESOLVE_TIMEOUT_MS = 1_500L
    }
}
