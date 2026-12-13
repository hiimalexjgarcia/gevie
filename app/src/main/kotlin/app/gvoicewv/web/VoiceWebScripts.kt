package app.gvoicewv.web

import android.content.Context
import android.content.res.Configuration
import app.gvoicewv.data.ThemeMode
import org.json.JSONObject

/**
 * Builds the CSS/JS snippets injected into the embedded web page and owns the
 * small amount of pure theme/asset logic shared by [SystemWebViewEngine] and the UI shell.
 *
 * Everything here is stateless: callers pass in the current [Context] or theme values and
 * receive ready-to-evaluate JavaScript, which keeps the engine free of string-building noise.
 */
internal object VoiceWebScripts {
    const val UI_FIXES_STYLE_ELEMENT_ID = "gvoice-wv-ui-fixes-css"
    const val MOBILE_STYLE_ELEMENT_ID = "gvoice-wv-mobile-css"
    const val DARK_WEBVIEW_BG_COLOR = 0xFF131314.toInt()

    fun isNightModeActive(context: Context): Boolean {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMask == Configuration.UI_MODE_NIGHT_YES
    }

    fun toJsThemeMode(themeMode: ThemeMode): String =
        when (themeMode) {
            ThemeMode.SYSTEM -> "system"
            ThemeMode.LIGHT -> "light"
            ThemeMode.DARK -> "dark"
        }

    fun buildThemeApplyJsCall(themeMode: ThemeMode, effectiveDark: Boolean): String {
        val modeLiteral = "\"${toJsThemeMode(themeMode)}\""
        return "window.__gvoiceWvDesiredTheme={mode:$modeLiteral,dark:$effectiveDark};" +
            "window.__gvoiceWvApplyTheme?.($modeLiteral,$effectiveDark);"
    }

    fun buildHighContrastJsCall(enabled: Boolean): String =
        "window.__gvoiceWvHighContrast=$enabled;window.__gvoiceWvSetHighContrast?.($enabled);"

    fun loadAssetText(appContext: Context, assetPath: String): String =
        appContext.assets.open(assetPath).bufferedReader().use { it.readText() }

    /**
     * Wraps [css] in a self-applying `<style>` injector (idempotent by [styleElementId]) and
     * appends [js], so a single `evaluateJavascript` call installs both on every page load.
     */
    fun buildStyleAndScriptInjector(styleElementId: String, css: String, js: String): String {
        val quotedCss = JSONObject.quote(css)
        val quotedId = JSONObject.quote(styleElementId)
        val cssInjector = """
            (function() {
              var css = $quotedCss;
              var styleId = $quotedId;
              function applyStyle() {
                var parent = document.head || document.documentElement;
                if (!parent) return false;
                var existing = document.getElementById(styleId);
                if (existing) {
                  if (existing.textContent !== css) {
                    existing.textContent = css;
                  }
                } else {
                  var style = document.createElement('style');
                  style.id = styleId;
                  style.textContent = css;
                  parent.appendChild(style);
                }
                return true;
              }
              if (!applyStyle()) {
                document.addEventListener('DOMContentLoaded', applyStyle, { once: true });
              }
            })();
        """.trimIndent()
        return "$cssInjector\n$js"
    }
}