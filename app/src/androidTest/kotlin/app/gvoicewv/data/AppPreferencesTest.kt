package app.gvoicewv.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppPreferencesTest {

    private lateinit var preferences: AppPreferences

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        preferences = AppPreferences(context)
    }

    @After
    fun tearDown() = runBlocking {
        preferences.setLayoutMode(LayoutMode.MOBILE_OPTIMIZED)
        preferences.setThemeMode(ThemeMode.SYSTEM)
        preferences.setBackgroundNotifications(true)
        preferences.setOptionsButtonOffsetDp(WrapperSettings.DEFAULT_OPTIONS_BUTTON_OFFSET_DP)
    }

    @Test
    fun settingsRoundTripThroughDataStore() = runBlocking {
        preferences.setLayoutMode(LayoutMode.DESKTOP_WIDE)
        preferences.setThemeMode(ThemeMode.DARK)
        preferences.setBackgroundNotifications(false)
        preferences.setOptionsButtonOffsetDp(212.5f)

        val updated = preferences.settings.first()
        assertEquals(LayoutMode.DESKTOP_WIDE, updated.layoutMode)
        assertEquals(ThemeMode.DARK, updated.themeMode)
        assertFalse(updated.backgroundNotifications)
        assertEquals(212.5f, updated.optionsButtonOffsetDp, 0.001f)

        preferences.setLayoutMode(LayoutMode.MOBILE_OPTIMIZED)
        preferences.setThemeMode(ThemeMode.SYSTEM)
        preferences.setBackgroundNotifications(true)
        preferences.setOptionsButtonOffsetDp(WrapperSettings.DEFAULT_OPTIONS_BUTTON_OFFSET_DP)

        val restored = preferences.settings.first()
        assertEquals(LayoutMode.MOBILE_OPTIMIZED, restored.layoutMode)
        assertEquals(ThemeMode.SYSTEM, restored.themeMode)
        assertTrue(restored.backgroundNotifications)
        assertEquals(WrapperSettings.DEFAULT_OPTIONS_BUTTON_OFFSET_DP, restored.optionsButtonOffsetDp, 0.001f)
    }

    @Test
    fun invalidOptionsButtonOffsetSanitizesToDefault() = runBlocking {
        preferences.setOptionsButtonOffsetDp(-5f)
        assertEquals(
            WrapperSettings.DEFAULT_OPTIONS_BUTTON_OFFSET_DP,
            preferences.settings.first().optionsButtonOffsetDp,
            0.001f,
        )

        preferences.setOptionsButtonOffsetDp(Float.NaN)
        assertEquals(
            WrapperSettings.DEFAULT_OPTIONS_BUTTON_OFFSET_DP,
            preferences.settings.first().optionsButtonOffsetDp,
            0.001f,
        )
    }
}
