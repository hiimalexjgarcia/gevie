package app.gvoicewv.web

import android.content.Context
import android.os.Build
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.gvoicewv.data.LayoutMode
import app.gvoicewv.data.ThemeMode

/**
 * Owns origin-scoped JS/CSS asset loading, `DOCUMENT_START_SCRIPT` registration, page-finish
 * re-injection, and WebSettings dark mode configuration for [SystemWebViewEngine].
 */
internal class VoiceScriptController(private val appContext: Context) {

    private val voiceUiFixesBaseScript: String by lazy {
        VoiceWebScripts.buildStyleAndScriptInjector(
            styleElementId = VoiceWebScripts.UI_FIXES_STYLE_ELEMENT_ID,
            css = loadAsset("web/voice_ui_fixes.css"),
            js = loadAsset("web/voice_ui_fixes.js"),
        )
    }
    private val notificationPolyfillJsText: String by lazy { loadAsset("web/notification_polyfill.js") }
    private val blobDownloadHelperJsText: String by lazy { loadAsset("web/blob_download_helper.js") }
    private val callLifecycleBridgeJsText: String by lazy { loadAsset("web/call_lifecycle_bridge.js") }
    private val voicemailAudioBridgeJsText: String by lazy { loadAsset("web/voicemail_audio_bridge.js") }
    private val shareComposeHelperJsText: String by lazy { loadAsset("web/share_compose_helper.js") }
    private val mobileInjectionScript: String by lazy {
        VoiceWebScripts.buildStyleAndScriptInjector(
            styleElementId = VoiceWebScripts.MOBILE_STYLE_ELEMENT_ID,
            css = loadAsset("web/mobile_layout.css"),
            js = loadAsset("web/mobile_layout.js"),
        )
    }

    private var voiceUiFixesScriptHandler: ScriptHandler? = null
    private var notificationPolyfillScriptHandler: ScriptHandler? = null
    private var blobDownloadScriptHandler: ScriptHandler? = null
    private var callLifecycleScriptHandler: ScriptHandler? = null
    private var voicemailAudioScriptHandler: ScriptHandler? = null
    private var shareComposeScriptHandler: ScriptHandler? = null
    private var mobileCssScriptHandler: ScriptHandler? = null

    fun installInitial(
        webView: WebView,
        themeMode: ThemeMode,
        effectiveDark: Boolean,
        notifPerm: String,
        micPerm: String,
        isAppForeground: Boolean,
        highContrast: Boolean = false,
    ) {
        updateTheme(webView, themeMode, effectiveDark, highContrast)
        updateNotificationPolyfill(webView, notifPerm, micPerm, isAppForeground)
        blobDownloadScriptHandler = replaceDocumentStartScript(
            webView,
            blobDownloadScriptHandler,
            blobDownloadHelperJsText,
        )
        callLifecycleScriptHandler = replaceDocumentStartScript(
            webView,
            callLifecycleScriptHandler,
            callLifecycleBridgeJsText,
        )
        voicemailAudioScriptHandler = replaceDocumentStartScript(
            webView,
            voicemailAudioScriptHandler,
            voicemailAudioBridgeJsText,
        )
        shareComposeScriptHandler = replaceDocumentStartScript(
            webView,
            shareComposeScriptHandler,
            shareComposeHelperJsText,
        )
    }

    fun updateTheme(
        webView: WebView,
        themeMode: ThemeMode,
        effectiveDark: Boolean,
        highContrast: Boolean = false,
    ) {
        voiceUiFixesScriptHandler = replaceDocumentStartScript(
            webView,
            voiceUiFixesScriptHandler,
            buildVoiceUiFixesScript(themeMode, effectiveDark, highContrast),
        )
    }

    fun setHighContrast(
        webView: WebView,
        enabled: Boolean,
        themeMode: ThemeMode = ThemeMode.SYSTEM,
        effectiveDark: Boolean = false,
        applyToLivePage: Boolean = false,
    ) {
        updateTheme(webView, themeMode, effectiveDark, enabled)
        if (applyToLivePage) {
            webView.evaluateJavascript(VoiceWebScripts.buildHighContrastJsCall(enabled), null)
        }
    }

    fun updateNotificationPolyfill(
        webView: WebView,
        notifPerm: String,
        micPerm: String,
        isAppForeground: Boolean,
    ) {
        notificationPolyfillScriptHandler = replaceDocumentStartScript(
            webView,
            notificationPolyfillScriptHandler,
            buildNotificationPolyfillScript(notifPerm, micPerm, isAppForeground),
        )
    }

    fun enableMobileLayout(webView: WebView, applyToLivePage: Boolean) {
        if (mobileCssScriptHandler == null) {
            mobileCssScriptHandler = replaceDocumentStartScript(webView, null, mobileInjectionScript)
        }
        if (applyToLivePage) {
            webView.evaluateJavascript(mobileInjectionScript, null)
        }
    }

    fun disableMobileLayout(webView: WebView, applyToLivePage: Boolean) {
        removeScriptHandler(mobileCssScriptHandler)
        mobileCssScriptHandler = null
        if (applyToLivePage) {
            webView.evaluateJavascript("window.__gvoiceWvDisableMobile?.();", null)
        }
    }

    fun reapplyOnVoicePageFinished(
        webView: WebView,
        themeMode: ThemeMode,
        effectiveDark: Boolean,
        layoutMode: LayoutMode?,
        notifPerm: String,
        micPerm: String,
        isAppForeground: Boolean,
        highContrast: Boolean = false,
    ) {
        // Clear the one-time init guard so the polyfill fully re-installs on every Voice page
        // load, including account switches where the SPA reloads without a new document context
        // but the web app's code may have replaced window.Notification with its own stub.
        webView.evaluateJavascript("window.__gvoiceWvNotifPolyfillInit = false;", null)
        webView.evaluateJavascript(
            buildNotificationPolyfillScript(notifPerm, micPerm, isAppForeground),
            null,
        )
        webView.evaluateJavascript(blobDownloadHelperJsText, null)
        webView.evaluateJavascript(callLifecycleBridgeJsText, null)
        webView.evaluateJavascript(voicemailAudioBridgeJsText, null)
        webView.evaluateJavascript(shareComposeHelperJsText, null)
        webView.evaluateJavascript(buildVoiceUiFixesScript(themeMode, effectiveDark, highContrast), null)
        if (layoutMode == LayoutMode.MOBILE_OPTIMIZED) {
            webView.evaluateJavascript(mobileInjectionScript, null)
        }
    }

    fun clear() {
        removeScriptHandler(mobileCssScriptHandler)
        mobileCssScriptHandler = null
        removeScriptHandler(voiceUiFixesScriptHandler)
        voiceUiFixesScriptHandler = null
        removeScriptHandler(notificationPolyfillScriptHandler)
        notificationPolyfillScriptHandler = null
        removeScriptHandler(blobDownloadScriptHandler)
        blobDownloadScriptHandler = null
        removeScriptHandler(callLifecycleScriptHandler)
        callLifecycleScriptHandler = null
        removeScriptHandler(voicemailAudioScriptHandler)
        voicemailAudioScriptHandler = null
        removeScriptHandler(shareComposeScriptHandler)
        shareComposeScriptHandler = null
    }

    fun applyDarkSettings(settings: WebSettings, isDark: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, isDark)
            }
        } else {
            @Suppress("DEPRECATION")
            if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
                WebSettingsCompat.setForceDarkStrategy(
                    settings,
                    WebSettingsCompat.DARK_STRATEGY_WEB_THEME_DARKENING_ONLY,
                )
            }
            @Suppress("DEPRECATION")
            if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
                WebSettingsCompat.setForceDark(
                    settings,
                    if (isDark) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF,
                )
            }
        }
    }

    private fun buildNotificationPolyfillScript(
        notifPerm: String,
        micPerm: String,
        isAppForeground: Boolean,
    ): String =
        "window.__gvoiceWvNotifPerm = \"$notifPerm\";\n" +
            "window.__gvoiceWvMicPerm = \"$micPerm\";\n" +
            "window.__gvoiceWvAppForeground = $isAppForeground;\n" +
            notificationPolyfillJsText

    private fun buildVoiceUiFixesScript(
        themeMode: ThemeMode,
        effectiveDark: Boolean,
        highContrast: Boolean,
    ): String {
        val modeLiteral = "\"${VoiceWebScripts.toJsThemeMode(themeMode)}\""
        return "window.__gvoiceWvDesiredTheme = { mode: $modeLiteral, dark: $effectiveDark };\n" +
            "window.__gvoiceWvHighContrast = $highContrast;\n$voiceUiFixesBaseScript"
    }

    private fun replaceDocumentStartScript(
        webView: WebView,
        current: ScriptHandler?,
        script: String,
    ): ScriptHandler? {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return null
        removeScriptHandler(current)
        return WebViewCompat.addDocumentStartJavaScript(
            webView,
            script,
            setOf(OriginPolicy.VOICE_ORIGIN),
        )
    }

    private fun removeScriptHandler(handler: ScriptHandler?) {
        if (handler != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            handler.remove()
        }
    }

    private fun loadAsset(assetPath: String): String =
        VoiceWebScripts.loadAssetText(appContext, assetPath)
}
