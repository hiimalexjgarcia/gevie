package app.gvoicewv.web

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView

/**
 * Keeps the embedded WebView attached to a tiny, non-interactive overlay window while the
 * Activity is in the background.
 *
 * Chromium freezes every JavaScript task queue in a hidden page after roughly one minute
 * (`blink::features::kStopInBackground`, enabled by default on Android). A detached WebView is
 * therefore unable to finish inbox sync or call [android.webkit.WebView]'s
 * notification bridge until the app is opened again. Hosting the WebView in a visible window
 * keeps `document.visibilityState == "visible"` and prevents that freeze.
 */
internal class BackgroundWebViewWindow(private val context: Context) {

    private val windowManager: WindowManager? =
        context.getSystemService(WindowManager::class.java)

    private var attached: Boolean = false

    val isAttached: Boolean
        get() = attached

    fun canHost(): Boolean = Settings.canDrawOverlays(context)

    fun attach(webView: WebView): Boolean {
        if (attached) return true
        if (!canHost()) return false

        val manager = windowManager ?: return false
        val sizePx = (context.resources.displayMetrics.density * OVERLAY_SIZE_DP)
            .toInt()
            .coerceAtLeast(1)
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            alpha = OVERLAY_ALPHA
        }

        return runCatching {
            (webView.parent as? ViewGroup)?.removeView(webView)
            manager.addView(webView, params)
            attached = true
            true
        }.getOrDefault(false)
    }

    fun detach(webView: WebView) {
        if (!attached) return
        attached = false
        runCatching { windowManager?.removeViewImmediate(webView) }
    }

    private companion object {
        const val OVERLAY_SIZE_DP = 2f
        const val OVERLAY_ALPHA = 0.01f
    }
}
