package app.gvoicewv.web

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Handles progress updates, `onShowFileChooser` media/document uploads, origin-gated
 * WebRTC audio permission requests, and `target="_blank"` / `window.open` popups through [OriginPolicy].
 */
class GVoiceChromeClient(
    private val updateState: ((WebEngineUiState) -> WebEngineUiState) -> Unit,
    private val onNavigateInApp: (String) -> Unit,
    private val onOpenExternalBrowser: (String) -> Unit,
    private val onDispatchSystemIntent: (String) -> Unit,
    private val computeCanGoBack: (WebView?) -> Boolean,
    private val onShowFileChooser: (ValueCallback<Array<Uri>>, FileChooserSpec) -> Boolean = { _, _ -> false },
    private val onAudioPermissionRequest: (PermissionRequest) -> Unit = { it.deny() },
    private val onAudioPermissionRequestCanceled: (PermissionRequest) -> Unit = {},
) : WebChromeClient() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        val canGoBack = computeCanGoBack(view)
        updateState { prev ->
            prev.copy(
                progress = newProgress,
                isLoading = newProgress < 100,
                canGoBack = canGoBack,
            )
        }
    }

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
    ): Boolean {
        val hostView = view ?: return false
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false

        val handledOnce = AtomicBoolean(false)
        val destroyed = AtomicBoolean(false)
        val popupWebView = WebView(hostView.context).apply {
            settings.javaScriptEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportMultipleWindows(false)
        }

        fun scheduleDestroy() {
            mainHandler.post {
                if (destroyed.compareAndSet(false, true)) {
                    popupWebView.stopLoading()
                    popupWebView.destroy()
                }
            }
        }

        popupWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                popup: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val req = request ?: return true
                val targetUrl = req.url?.toString().orEmpty()
                if (handledOnce.compareAndSet(false, true)) {
                    when (OriginPolicy.classify(targetUrl)) {
                        OriginPolicy.Destination.VOICE_APP,
                        OriginPolicy.Destination.AUTH_OR_INFRA -> {
                            onNavigateInApp(targetUrl)
                        }

                        OriginPolicy.Destination.EXTERNAL_BROWSER -> {
                            if (isUserGesture || req.hasGesture()) {
                                onOpenExternalBrowser(OriginPolicy.unwrapRedirect(targetUrl))
                            }
                        }

                        OriginPolicy.Destination.SYSTEM_INTENT -> {
                            if (isUserGesture || req.hasGesture()) {
                                onDispatchSystemIntent(targetUrl)
                            }
                        }

                        OriginPolicy.Destination.BLOCKED -> Unit
                    }
                }
                scheduleDestroy()
                return true
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                scheduleDestroy()
                return true
            }
        }

        // Guard against window.open() calls that never trigger a navigation.
        mainHandler.postDelayed({
            if (destroyed.compareAndSet(false, true)) {
                popupWebView.stopLoading()
                popupWebView.destroy()
            }
        }, 5_000L)

        transport.webView = popupWebView
        resultMsg.sendToTarget()
        return true
    }

    override fun onShowFileChooser(
        webView: WebView?,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: FileChooserParams?,
    ): Boolean {
        val callback = filePathCallback ?: return false
        if (OriginPolicy.classify(webView?.url) != OriginPolicy.Destination.VOICE_APP) {
            return false
        }
        val spec = FileChooserResolver.resolve(
            acceptTypes = fileChooserParams?.acceptTypes?.toList().orEmpty(),
            allowMultiple = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE,
        )
        return onShowFileChooser(callback, spec)
    }

    override fun onPermissionRequest(request: PermissionRequest?) {
        val req = request ?: return
        val allowed = WebPermissionPolicy.filterGrantableResources(
            origin = req.origin?.toString(),
            requestedResources = req.resources?.toList().orEmpty(),
        )
        if (allowed.isEmpty()) {
            req.deny()
            return
        }
        onAudioPermissionRequest(req)
    }

    override fun onPermissionRequestCanceled(request: PermissionRequest?) {
        if (request != null) {
            onAudioPermissionRequestCanceled(request)
        }
    }
}
