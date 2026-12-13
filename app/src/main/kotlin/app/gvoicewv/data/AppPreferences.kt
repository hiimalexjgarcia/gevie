package app.gvoicewv.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "gvoice_prefs")

enum class LayoutMode {
    MOBILE_OPTIMIZED,
    DESKTOP_WIDE,
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

data class WrapperSettings(
    val layoutMode: LayoutMode = LayoutMode.MOBILE_OPTIMIZED,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val backgroundNotifications: Boolean = true,
    val optionsButtonOffsetDp: Float = DEFAULT_OPTIONS_BUTTON_OFFSET_DP,
) {
    companion object {
        const val DEFAULT_OPTIONS_BUTTON_OFFSET_DP = 96f
    }
}

internal fun sanitizeOptionsButtonOffsetDp(raw: Float?): Float =
    raw?.takeIf { it.isFinite() && it >= 0f } ?: WrapperSettings.DEFAULT_OPTIONS_BUTTON_OFFSET_DP

/**
 * Persists user-configurable wrapper preferences backed by Jetpack DataStore.
 */
class AppPreferences(private val context: Context) {
    private object Keys {
        val LEGACY_MOBILE_CSS_ENABLED = booleanPreferencesKey("mobile_css_enabled")
        val LAYOUT_MODE = stringPreferencesKey("layout_mode")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val BACKGROUND_NOTIFICATIONS = booleanPreferencesKey("background_notifications")
        val OPTIONS_BUTTON_OFFSET_DP = floatPreferencesKey("options_button_offset_dp")
    }

    val settings: Flow<WrapperSettings> =
        context.dataStore.data.map { prefs ->
            val rawLayout = prefs[Keys.LAYOUT_MODE]
            val layoutMode = enumValues<LayoutMode>().firstOrNull { it.name == rawLayout }
                ?: when (prefs[Keys.LEGACY_MOBILE_CSS_ENABLED]) {
                    false -> LayoutMode.DESKTOP_WIDE
                    else -> LayoutMode.MOBILE_OPTIMIZED
                }

            val rawTheme = prefs[Keys.THEME_MODE]
            val themeMode = enumValues<ThemeMode>().firstOrNull { it.name == rawTheme }
                ?: ThemeMode.SYSTEM

            val backgroundNotifications = prefs[Keys.BACKGROUND_NOTIFICATIONS] ?: true
            val optionsButtonOffsetDp = sanitizeOptionsButtonOffsetDp(prefs[Keys.OPTIONS_BUTTON_OFFSET_DP])

            WrapperSettings(
                layoutMode = layoutMode,
                themeMode = themeMode,
                backgroundNotifications = backgroundNotifications,
                optionsButtonOffsetDp = optionsButtonOffsetDp,
            )
        }.distinctUntilChanged()

    suspend fun setLayoutMode(mode: LayoutMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAYOUT_MODE] = mode.name
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun setBackgroundNotifications(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.BACKGROUND_NOTIFICATIONS] = enabled
        }
    }

    suspend fun setOptionsButtonOffsetDp(offsetDp: Float) {
        val sanitized = sanitizeOptionsButtonOffsetDp(offsetDp)
        context.dataStore.edit { prefs ->
            prefs[Keys.OPTIONS_BUTTON_OFFSET_DP] = sanitized
        }
    }
}
