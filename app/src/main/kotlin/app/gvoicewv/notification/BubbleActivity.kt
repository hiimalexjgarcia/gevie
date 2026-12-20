package app.gvoicewv.notification

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.gvoicewv.FileChooserLauncher
import app.gvoicewv.ShareIntents
import app.gvoicewv.account.Account
import app.gvoicewv.data.AppPreferences
import app.gvoicewv.data.LayoutMode
import app.gvoicewv.data.ThemeMode
import app.gvoicewv.ui.GVoiceTheme
import app.gvoicewv.web.ExternalIntentDispatcher
import app.gvoicewv.web.GVoiceChromeClient
import app.gvoicewv.web.GVoiceWebViewClient
import app.gvoicewv.web.OriginPolicy
import app.gvoicewv.web.VoiceScriptController
import app.gvoicewv.web.VoiceWebScripts
import app.gvoicewv.web.WebEngineHost
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Embedded Activity hosted inside Android Chat Bubbles (`allowEmbedded="true"`,
 * `documentLaunchMode="always"`). Runs its own WebView bound to the owning account's WebKit
 * [androidx.webkit.Profile] so bubble interactions stay isolated from [app.gvoicewv.MainActivity].
 */
class BubbleActivity : ComponentActivity() {

    private data class BubbleTarget(
        val accountId: String,
        val notifKey: String?,
        val tag: String?,
        val title: String,
        val rawTitle: String,
        val phoneNumber: String?,
        val snippet: String,
        val explicitUrl: String?,
    )

    private var webView: WebView? = null
    private var scriptController: VoiceScriptController? = null
    private lateinit var fileChooserLauncher: FileChooserLauncher
    private var currentThemeMode: ThemeMode = ThemeMode.SYSTEM
    private var currentEffectiveDark: Boolean = false
    private val effectiveDarkState = mutableStateOf(false)
    private var currentHighContrast: Boolean = false
    private var currentTarget: BubbleTarget? = null
    private var pendingFallbackTarget: BubbleTarget? = null
    private var trackedOpenBubble: Pair<String, String>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        fileChooserLauncher = FileChooserLauncher(this)

        val initialTarget = parseTarget(intent)
        trackOpenBubble(initialTarget.accountId, initialTarget.tag)
        val profileName = Account.profileNameFor(initialTarget.accountId)

        val controller = VoiceScriptController(applicationContext).also { scriptController = it }
        val externalIntents = ExternalIntentDispatcher(this)
        val systemDark = VoiceWebScripts.isNightModeActive(this)
        currentEffectiveDark = systemDark
        effectiveDarkState.value = systemDark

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
                    controller.reapplyOnVoicePageFinished(
                        webView = view,
                        themeMode = currentThemeMode,
                        effectiveDark = currentEffectiveDark,
                        layoutMode = LayoutMode.MOBILE_OPTIMIZED,
                        notifPerm = NotificationHelper.jsPermissionState(applicationContext),
                        micPerm = "prompt",
                        isAppForeground = true,
                        highContrast = currentHighContrast,
                    )
                    val pageUrl = view.url
                    if (BubbleAvatarPolicy.isValidVoiceConversationUrl(pageUrl)) {
                        currentTarget?.let { target ->
                            BubbleConversationStore.recordConversationUrl(
                                accountId = target.accountId,
                                tag = target.tag,
                                senderKey = target.rawTitle,
                                url = pageUrl,
                            )
                        }
                        pendingFallbackTarget = null
                    } else {
                        pendingFallbackTarget?.let { t ->
                            val js = "window.__gvoiceWvOpenConversation?.(" +
                                "${JSONObject.quote(t.title)}, " +
                                "${JSONObject.quote(t.rawTitle)}, " +
                                "${JSONObject.quote(t.phoneNumber.orEmpty())}, " +
                                "${JSONObject.quote(t.snippet)});"
                            view.evaluateJavascript(js, null)
                        }
                    }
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
            val themeMode = prefs?.themeMode ?: ThemeMode.SYSTEM
            val effectiveDark = when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> systemDark
            }
            val highContrast = prefs?.highContrast == true
            currentThemeMode = themeMode
            currentEffectiveDark = effectiveDark
            effectiveDarkState.value = effectiveDark
            currentHighContrast = highContrast
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !effectiveDark
                isAppearanceLightNavigationBars = !effectiveDark
            }
            controller.applyDarkSettings(bubbleWebView.settings, effectiveDark)
            controller.updateTheme(bubbleWebView, themeMode, effectiveDark, highContrast)
            controller.setHighContrast(
                bubbleWebView,
                enabled = highContrast,
                themeMode = themeMode,
                effectiveDark = effectiveDark,
                applyToLivePage = false,
            )
            loadTargetConversation(bubbleWebView, initialTarget)
        }

        setContent {
            val effectiveDark by effectiveDarkState
            GVoiceTheme(darkTheme = effectiveDark) {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    AndroidView(
                        factory = { bubbleWebView },
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing),
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val nextTarget = parseTarget(intent)
        val view = webView ?: return
        if (nextTarget.accountId == currentTarget?.accountId &&
            (nextTarget.tag != currentTarget?.tag || !BubbleAvatarPolicy.isValidVoiceConversationUrl(view.url))
        ) {
            trackOpenBubble(nextTarget.accountId, nextTarget.tag)
            loadTargetConversation(view, nextTarget)
        }
    }

    override fun onDestroy() {
        trackOpenBubble("", null)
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

    private fun loadTargetConversation(targetView: WebView, target: BubbleTarget) {
        lifecycleScope.launch {
            var resolvedUrl = target.explicitUrl?.takeIf(BubbleAvatarPolicy::isValidVoiceConversationUrl)
                ?: BubbleConversationStore.getUrlForTag(target.accountId, target.tag)

            if (resolvedUrl == null && !target.notifKey.isNullOrBlank()) {
                BubbleConversationStore.suppressWebCloseTemporarily(target.accountId, target.tag)
                val bridgeUrl = suspendCancellableCoroutine<String?> { cont ->
                    val resumed = AtomicBoolean(false)
                    WebEngineHost.resolveNotificationConversationUrl(
                        accountId = target.accountId,
                        notifKey = target.notifKey,
                    ) { url ->
                        if (resumed.compareAndSet(false, true) && cont.isActive) {
                            cont.resume(url)
                        }
                    }
                }
                if (BubbleAvatarPolicy.isValidVoiceConversationUrl(bridgeUrl)) {
                    BubbleConversationStore.recordConversationUrl(
                        accountId = target.accountId,
                        tag = target.tag,
                        senderKey = target.rawTitle,
                        url = bridgeUrl,
                    )
                    resolvedUrl = bridgeUrl
                }
            }

            if (resolvedUrl == null) {
                resolvedUrl = BubbleConversationStore.getFallbackUrlForSender(target.accountId, target.rawTitle)
            }

            if (isDestroyed || isFinishing) return@launch
            currentTarget = target
            pendingFallbackTarget = target
            targetView.loadUrl(resolvedUrl ?: "${OriginPolicy.VOICE_ORIGIN}/u/0/messages")
        }
    }

    private fun trackOpenBubble(accountId: String, tag: String?) {
        val next = tag?.takeIf { it.isNotBlank() }?.let { accountId to it }
        if (trackedOpenBubble == next) return
        trackedOpenBubble?.let { (prevAcct, prevTag) ->
            BubbleConversationStore.markBubbleClosed(prevAcct, prevTag)
        }
        next?.let { (acct, t) ->
            BubbleConversationStore.markBubbleOpen(acct, t)
        }
        trackedOpenBubble = next
    }

    private fun parseTarget(incoming: Intent?): BubbleTarget {
        val accountId = incoming?.getStringExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT)
            ?.trim()
            .takeUnless { it.isNullOrEmpty() }
            ?: Account.DEFAULT_ID
        val notifKey = incoming?.getStringExtra(NotificationHelper.EXTRA_NOTIF_KEY)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val tag = incoming?.getStringExtra(NotificationHelper.EXTRA_NOTIF_TAG)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val title = incoming?.getStringExtra(EXTRA_CONVERSATION_TITLE)
            ?.trim()
            .orEmpty()
        val rawTitle = incoming?.getStringExtra(EXTRA_RAW_SENDER_TITLE)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: title
        val phoneNumber = incoming?.getStringExtra(EXTRA_PHONE_NUMBER)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val snippet = incoming?.getStringExtra(EXTRA_MESSAGE_SNIPPET)
            ?.trim()
            .orEmpty()
        val explicitUrl = incoming?.getStringExtra(EXTRA_CONVERSATION_URL)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return BubbleTarget(
            accountId = accountId,
            notifKey = notifKey,
            tag = tag,
            title = title,
            rawTitle = rawTitle,
            phoneNumber = phoneNumber,
            snippet = snippet,
            explicitUrl = explicitUrl,
        )
    }

    companion object {
        const val EXTRA_CONVERSATION_TITLE = "extra_conversation_title"
        const val EXTRA_RAW_SENDER_TITLE = "extra_raw_sender_title"
        const val EXTRA_PHONE_NUMBER = "extra_phone_number"
        const val EXTRA_MESSAGE_SNIPPET = "extra_message_snippet"
        const val EXTRA_CONVERSATION_URL = "extra_conversation_url"
    }
}
