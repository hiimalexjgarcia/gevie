package app.gvoicewv.web

import android.graphics.Bitmap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Enforces [OriginPolicy] on navigation requests, unwraps outbound redirector links,
 * tracks meaningful back-stack history, and surfaces main-frame errors or auth blocks.
 */
class GVoiceWebViewClient(
    private val updateState: ((WebEngineUiState) -> WebEngineUiState) -> Unit,
    private val openExternalBrowser: (String) -> Unit,
    private val dispatchSystemIntent: (String) -> Unit,
    private val flushCookies: () -> Unit,
    private val onVoicePageFinished: (WebView) -> Unit = {},
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val req = request ?: return false
        val targetUrl = req.url?.toString() ?: return true
        return when (OriginPolicy.classify(targetUrl)) {
            OriginPolicy.Destination.VOICE_APP,
            OriginPolicy.Destination.AUTH_OR_INFRA -> false

            OriginPolicy.Destination.EXTERNAL_BROWSER -> {
                if (req.isForMainFrame || req.hasGesture()) {
                    val effectiveUrl = OriginPolicy.unwrapRedirect(targetUrl)
                    openExternalBrowser(effectiveUrl)
                }
                true
            }

            OriginPolicy.Destination.SYSTEM_INTENT -> {
                if (req.isForMainFrame || req.hasGesture()) {
                    dispatchSystemIntent(targetUrl)
                }
                true
            }

            OriginPolicy.Destination.BLOCKED -> true
        }
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        val current = url.orEmpty()
        val isAuthRejected = OriginPolicy.isAuthRejection(current)
        val isVoiceOrigin = OriginPolicy.classify(current) == OriginPolicy.Destination.VOICE_APP
        val canGoBack = computeCanGoBack(view)
        updateState { prev ->
            prev.copy(
                currentUrl = current.ifEmpty { prev.currentUrl },
                isLoading = true,
                pageError = null,
                canGoBack = canGoBack,
                authBlockedMessage = when {
                    isAuthRejected -> AUTH_REJECTED_DIAGNOSTIC
                    isVoiceOrigin -> null
                    else -> prev.authBlockedMessage
                },
            )
        }
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        val current = url.orEmpty()
        val canGoBack = computeCanGoBack(view)
        val isAuthRejected = OriginPolicy.isAuthRejection(current)
        val isVoiceOrigin = OriginPolicy.classify(current) == OriginPolicy.Destination.VOICE_APP
        updateState { prev ->
            prev.copy(
                currentUrl = current.ifEmpty { prev.currentUrl },
                canGoBack = canGoBack,
                authBlockedMessage = when {
                    isAuthRejected -> AUTH_REJECTED_DIAGNOSTIC
                    isVoiceOrigin -> null
                    else -> prev.authBlockedMessage
                },
            )
        }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        val current = url.orEmpty()
        val canGoBack = computeCanGoBack(view)
        updateState { prev ->
            prev.copy(
                currentUrl = current.ifEmpty { prev.currentUrl },
                isLoading = false,
                progress = 100,
                canGoBack = canGoBack,
            )
        }
        val dest = OriginPolicy.classify(current)
        if (dest == OriginPolicy.Destination.VOICE_APP && view != null) {
            onVoicePageFinished(view)
        }
        if (dest == OriginPolicy.Destination.VOICE_APP || dest == OriginPolicy.Destination.AUTH_OR_INFRA) {
            flushCookies()
        }
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
    ) {
        val req = request ?: return
        if (!req.isForMainFrame) return

        val description = error?.description?.toString().orEmpty()
        if (description.contains("ERR_ABORTED", ignoreCase = true)) return

        val message = description.ifBlank {
            "Network error (${error?.errorCode ?: -1})"
        }
        updateState { prev ->
            prev.copy(
                isLoading = false,
                pageError = message,
            )
        }
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
    ) {
        val req = request ?: return
        if (!req.isForMainFrame) return

        val statusCode = errorResponse?.statusCode ?: return
        if (OriginPolicy.isAuthRejection(req.url?.toString(), statusCode)) {
            updateState { prev ->
                prev.copy(
                    isLoading = false,
                    authBlockedMessage = AUTH_REJECTED_DIAGNOSTIC,
                )
            }
        }
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        updateState { prev ->
            prev.copy(
                isLoading = false,
                pageError = "WebView renderer process stopped. Tap Retry to reload.",
            )
        }
        return true
    }

    companion object {
        const val AUTH_REJECTED_DIAGNOSTIC =
            "Sign-In blocked this embedded WebView (403 disallowed_useragent). " +
                "Update Android System WebView or sign in using an external browser."

        fun computeCanGoBack(view: WebView?): Boolean {
            if (view == null || !view.canGoBack()) return false
            val list = view.copyBackForwardList()
            val urls = (0 until list.size).map { idx -> list.getItemAtIndex(idx).url.orEmpty() }
            return OriginPolicy.hasMeaningfulBackHistory(urls, list.currentIndex)
        }
    }
}
