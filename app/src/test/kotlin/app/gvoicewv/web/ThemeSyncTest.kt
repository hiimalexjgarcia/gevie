package app.gvoicewv.web

import app.gvoicewv.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeSyncTest {

    @Test
    fun `toJsThemeMode maps enum values to expected strings`() {
        assertEquals("system", VoiceWebScripts.toJsThemeMode(ThemeMode.SYSTEM))
        assertEquals("light", VoiceWebScripts.toJsThemeMode(ThemeMode.LIGHT))
        assertEquals("dark", VoiceWebScripts.toJsThemeMode(ThemeMode.DARK))
    }

    @Test
    fun `buildThemeApplyJsCall generates valid JS payload for dark light and system`() {
        assertEquals(
            "window.__gvoiceWvDesiredTheme={mode:\"dark\",dark:true};window.__gvoiceWvApplyTheme?.(\"dark\",true);",
            VoiceWebScripts.buildThemeApplyJsCall(ThemeMode.DARK, effectiveDark = true),
        )
        assertEquals(
            "window.__gvoiceWvDesiredTheme={mode:\"light\",dark:false};window.__gvoiceWvApplyTheme?.(\"light\",false);",
            VoiceWebScripts.buildThemeApplyJsCall(ThemeMode.LIGHT, effectiveDark = false),
        )
        assertEquals(
            "window.__gvoiceWvDesiredTheme={mode:\"system\",dark:true};window.__gvoiceWvApplyTheme?.(\"system\",true);",
            VoiceWebScripts.buildThemeApplyJsCall(ThemeMode.SYSTEM, effectiveDark = true),
        )
    }

    @Test
    fun `buildHighContrastJsCall generates high contrast state and helper invocation`() {
        val enabledCall = VoiceWebScripts.buildHighContrastJsCall(true)
        val disabledCall = VoiceWebScripts.buildHighContrastJsCall(false)
        assert(enabledCall.contains("true") && enabledCall.contains("__gvoiceWvSetHighContrast"))
        assert(disabledCall.contains("false") && disabledCall.contains("__gvoiceWvSetHighContrast"))
    }
}
