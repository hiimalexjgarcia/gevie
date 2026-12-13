package app.gvoicewv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AppPreferencesSanitizerTest {

    @Test
    fun `sanitizeOptionsButtonOffsetDp returns default for null, negative, or non-finite values`() {
        val defaultOffset = WrapperSettings.DEFAULT_OPTIONS_BUTTON_OFFSET_DP
        assertEquals(defaultOffset, sanitizeOptionsButtonOffsetDp(null), 0f)
        assertEquals(defaultOffset, sanitizeOptionsButtonOffsetDp(-1f), 0f)
        assertEquals(defaultOffset, sanitizeOptionsButtonOffsetDp(-0.01f), 0f)
        assertEquals(defaultOffset, sanitizeOptionsButtonOffsetDp(Float.NaN), 0f)
        assertEquals(defaultOffset, sanitizeOptionsButtonOffsetDp(Float.POSITIVE_INFINITY), 0f)
        assertEquals(defaultOffset, sanitizeOptionsButtonOffsetDp(Float.NEGATIVE_INFINITY), 0f)
    }

    @Test
    fun `sanitizeOptionsButtonOffsetDp preserves zero and positive finite values`() {
        assertEquals(0f, sanitizeOptionsButtonOffsetDp(0f), 0f)
        assertEquals(240.5f, sanitizeOptionsButtonOffsetDp(240.5f), 0f)
    }
}
