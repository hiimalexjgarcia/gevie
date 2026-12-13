package app.gvoicewv.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPermissionPolicyTest {

    @Test
    fun `audio capture is granted only for voice web origin`() {
        val allowed = WebPermissionPolicy.filterGrantableResources(
            origin = "https://voice.google.com/",
            requestedResources = listOf(WebPermissionPolicy.RESOURCE_AUDIO_CAPTURE),
        )
        assertEquals(listOf(WebPermissionPolicy.RESOURCE_AUDIO_CAPTURE), allowed)
    }

    @Test
    fun `video capture and protected-id resources are filtered out on voice origin`() {
        val allowed = WebPermissionPolicy.filterGrantableResources(
            origin = "https://voice.google.com",
            requestedResources = listOf(
                "android.webkit.resource.VIDEO_CAPTURE",
                WebPermissionPolicy.RESOURCE_AUDIO_CAPTURE,
                "android.webkit.resource.PROTECTED_MEDIA_ID",
                WebPermissionPolicy.RESOURCE_AUDIO_CAPTURE,
            ),
        )
        assertEquals(listOf(WebPermissionPolicy.RESOURCE_AUDIO_CAPTURE), allowed)
    }

    @Test
    fun `third party auth and null origins are denied all resources`() {
        assertTrue(
            WebPermissionPolicy.filterGrantableResources(
                origin = "https://accounts.google.com",
                requestedResources = listOf(WebPermissionPolicy.RESOURCE_AUDIO_CAPTURE),
            ).isEmpty(),
        )
        assertTrue(
            WebPermissionPolicy.filterGrantableResources(
                origin = "https://example.com",
                requestedResources = listOf(WebPermissionPolicy.RESOURCE_AUDIO_CAPTURE),
            ).isEmpty(),
        )
        assertTrue(
            WebPermissionPolicy.filterGrantableResources(
                origin = null,
                requestedResources = listOf(WebPermissionPolicy.RESOURCE_AUDIO_CAPTURE),
            ).isEmpty(),
        )
    }
}
