package app.gvoicewv.web

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * Verifies the multi-account foundation: two named WebKit profiles have independent cookie jars,
 * so several accounts can stay signed in at once without seeing each other's session.
 *
 * WebKit profile and CookieManager calls must run on the UI thread, so the work is marshalled with
 * `runOnMainSync` and the captured results are asserted on the instrumentation thread.
 */
@RunWith(AndroidJUnit4::class)
class ProfileCookieIsolationTest {

    private val profileA = "gvoice_test_a"
    private val profileB = "gvoice_test_b"
    private val url = "https://accounts.google.com"

    private data class Outcome(val distinctManagers: Boolean, val seenByA: String, val seenByB: String)

    @After
    fun tearDown() {
        runCatching {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val store = ProfileStore.getInstance()
                store.deleteProfile(profileA)
                store.deleteProfile(profileB)
            }
        }
    }

    @Test
    fun distinctProfilesHaveIsolatedCookies() {
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))

        val outcome = AtomicReference<Outcome>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val store = ProfileStore.getInstance()
            val cookiesA = store.getOrCreateProfile(profileA).getCookieManager()
            val cookiesB = store.getOrCreateProfile(profileB).getCookieManager()
            val distinct = cookiesA !== cookiesB

            cookiesA.removeAllCookies(null)
            cookiesB.removeAllCookies(null)
            cookiesA.setCookie(url, "gv_profile=alpha; path=/")
            cookiesA.flush()
            cookiesB.setCookie(url, "gv_profile=beta; path=/")
            cookiesB.flush()

            val seenByA = cookiesA.getCookie(url).orEmpty()
            val seenByB = cookiesB.getCookie(url).orEmpty()
            cookiesA.removeAllCookies(null)
            cookiesB.removeAllCookies(null)
            outcome.set(Outcome(distinct, seenByA, seenByB))
        }

        val result = outcome.get()
        assertTrue("profiles must not share a CookieManager", result.distinctManagers)
        assertTrue("profile A should see its own cookie", result.seenByA.contains("gv_profile=alpha"))
        assertFalse("profile A must not see profile B's cookie", result.seenByA.contains("gv_profile=beta"))
        assertTrue("profile B should see its own cookie", result.seenByB.contains("gv_profile=beta"))
        assertFalse("profile B must not see profile A's cookie", result.seenByB.contains("gv_profile=alpha"))
        assertEquals("", result.seenByA.takeIf { it.isBlank() } ?: "")
    }
}