package app.gvoicewv.web

import app.gvoicewv.data.LayoutMode
import app.gvoicewv.data.ThemeMode
import kotlinx.coroutines.flow.StateFlow

data class WebEngineUiState(
    val currentUrl: String = OriginPolicy.VOICE_HOME_URL,
    val isLoading: Boolean = true,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val authBlockedMessage: String? = null,
    val pageError: String? = null,
)

/**
 * Abstraction over the embedded web engine decoupling Activity and Compose UI
 * orchestration from the underlying WebView implementation.
 */
interface WebEngineController {
    val state: StateFlow<WebEngineUiState>

    fun loadUrl(url: String)

    fun reload()

    fun goBack(): Boolean

    fun setLayoutMode(mode: LayoutMode)

    fun setTheme(themeMode: ThemeMode, effectiveDark: Boolean)

    fun dismissAuthBlockedBanner()

    fun flushCookies()

    fun destroy()
}

/**
 * Returns true when an engine already has a loaded or in-flight page so bring-to-front intents
 * avoid triggering a redundant reload of the default landing URL.
 */
internal fun isWebPageActive(
    isDestroyed: Boolean,
    hasRequestedLoad: Boolean,
    currentUrl: String?,
): Boolean {
    if (isDestroyed) return false
    if (hasRequestedLoad) return true
    val trimmed = currentUrl?.trim().orEmpty()
    return trimmed.isNotEmpty() && !trimmed.equals("about:blank", ignoreCase = true)
}
