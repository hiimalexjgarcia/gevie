package app.gvoicewv.notification

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.gvoicewv.FileChooserLauncher
import app.gvoicewv.ShareIntents
import app.gvoicewv.account.Account
import app.gvoicewv.data.AppPreferences
import app.gvoicewv.data.LayoutMode
import app.gvoicewv.ui.GVoiceTheme
import app.gvoicewv.web.ExternalIntentDispatcher
import app.gvoicewv.web.GVoiceChromeClient
import app.gvoicewv.web.GVoiceWebViewClient
import app.gvoicewv.web.OriginPolicy
import app.gvoicewv.web.VoiceScriptController
import app.gvoicewv.web.VoiceWebScripts
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Embedded Activity hosted inside Android Chat Bubbles (`allowEmbedded="true"`,
 * `documentLaunchMode="always"`). Runs its own WebView bound to the owning account's WebKit
 * [androidx.webkit.Profile] so bubble interactions stay isolated from [app.gvoicewv.MainActivity].
 */
class BubbleActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var scriptController: VoiceScriptController? = null
    private lateinit var fileChooserLauncher: FileChooserLauncher

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        fileChooserLauncher = FileChooserLauncher(this)

        val accountId = intent?.getStringExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT)
            ?.trim()
            .takeUnless { it.isNullOrEmpty() }
            ?: Account.DEFAULT_ID
        val profileName = Account.profileNameFor(accountId)

        val controller = VoiceScriptController(applicationContext).also { scriptController = it }
        val externalIntents = ExternalIntentDispatcher(this)
        val systemDark = VoiceWebScripts.isNightModeActive(this)

        val bubbleWebView = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(if (systemDark) VoiceWebScripts.DARK_WEBVIEW_BG_COLOR else Color.WHITE)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportMultipleWindows(true)
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                WebViewCompat.setProfile(this, profileName)
            }
            val cookieManager = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile(profileName).getCookieManager()
            } else {
                CookieManager.getInstance()
            }
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            webViewClient = GVoiceWebViewClient(
                updateState = {},
                openExternalBrowser = externalIntents::openInExternalBrowser,
                dispatchSystemIntent = externalIntents::dispatchSystemScheme,
                flushCookies = { runCatching { cookieManager.flush() } },
                onVoicePageFinished = { view ->
                    val effectiveDark = VoiceWebScripts.isNightModeActive(this@BubbleActivity)
                    controller.reapplyOnVoicePageFinished(
                        webView = view,
                        themeMode = app.gvoicewv.data.ThemeMode.SYSTEM,
                        effectiveDark = effectiveDark,
                        layoutMode = LayoutMode.MOBILE_OPTIMIZED,
                        notifPerm = NotificationHelper.jsPermissionState(applicationContext),
                        micPerm = "prompt",
                        isAppForeground = true,
                    )
                },
            )
            webChromeClient = GVoiceChromeClient(
                updateState = {},
                onNavigateInApp = { url -> loadUrl(url) },
                onOpenExternalBrowser = { url -> ShareIntents.openExternalUrl(this@BubbleActivity, url) },
                onDispatchSystemIntent = externalIntents::dispatchSystemScheme,
                computeCanGoBack = GVoiceWebViewClient.Companion::computeCanGoBack,
                onShowFileChooser = fileChooserLauncher::launch,
            )
        }.also { webView = it }

        controller.enableMobileLayout(bubbleWebView, applyToLivePage = false)
        lifecycleScope.launch {
            val prefs = runCatching { AppPreferences(applicationContext).settings.first() }.getOrNull()
            val effectiveDark = when (prefs?.themeMode) {
                app.gvoicewv.data.ThemeMode.DARK -> true
                app.gvoicewv.data.ThemeMode.LIGHT -> false
                else -> systemDark
            }
            controller.applyDarkSettings(bubbleWebView.settings, effectiveDark)
            controller.updateTheme(
                bubbleWebView,
                prefs?.themeMode ?: app.gvoicewv.data.ThemeMode.SYSTEM,
                effectiveDark,
            )
            controller.setHighContrast(
                bubbleWebView,
                enabled = prefs?.highContrast == true,
                themeMode = prefs?.themeMode ?: app.gvoicewv.data.ThemeMode.SYSTEM,
                effectiveDark = effectiveDark,
                applyToLivePage = false,
            )
            bubbleWebView.loadUrl("${OriginPolicy.VOICE_ORIGIN}/u/0/messages")
        }

        setContent {
            GVoiceTheme {
                AndroidView(
                    factory = { bubbleWebView },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    override fun onDestroy() {
        fileChooserLauncher.cancelPending()
        scriptController?.clear()
        webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CONVERSATION_TITLE = "extra_conversation_title"
    }
}
