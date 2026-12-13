package app.gvoicewv.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileChooserResolverTest {

    @Test
    fun `image accept types resolve to VisualMedia IMAGE_ONLY`() {
        assertEquals(
            FileChooserSpec.VisualMedia(VisualMediaFilter.IMAGE_ONLY, allowMultiple = false),
            FileChooserResolver.resolve(listOf("image/*"), allowMultiple = false),
        )
        assertEquals(
            FileChooserSpec.VisualMedia(VisualMediaFilter.IMAGE_ONLY, allowMultiple = true),
            FileChooserResolver.resolve(listOf(".jpg,.png,image/webp"), allowMultiple = true),
        )
    }

    @Test
    fun `video accept types resolve to VisualMedia VIDEO_ONLY`() {
        assertEquals(
            FileChooserSpec.VisualMedia(VisualMediaFilter.VIDEO_ONLY, allowMultiple = false),
            FileChooserResolver.resolve(listOf("video/*"), allowMultiple = false),
        )
        assertEquals(
            FileChooserSpec.VisualMedia(VisualMediaFilter.VIDEO_ONLY, allowMultiple = true),
            FileChooserResolver.resolve(listOf(".mp4", ".mov"), allowMultiple = true),
        )
    }

    @Test
    fun `mixed image and video accept types resolve to VisualMedia IMAGE_AND_VIDEO`() {
        assertEquals(
            FileChooserSpec.VisualMedia(VisualMediaFilter.IMAGE_AND_VIDEO, allowMultiple = true),
            FileChooserResolver.resolve(listOf("image/*,video/*"), allowMultiple = true),
        )
        assertEquals(
            FileChooserSpec.VisualMedia(VisualMediaFilter.IMAGE_AND_VIDEO, allowMultiple = false),
            FileChooserResolver.resolve(listOf(".png", ".mp4"), allowMultiple = false),
        )
    }

    @Test
    fun `single non-visual mime or extension resolves to specific GenericContent`() {
        assertEquals(
            FileChooserSpec.GenericContent("audio/*", allowMultiple = false),
            FileChooserResolver.resolve(listOf("audio/*"), allowMultiple = false),
        )
        assertEquals(
            FileChooserSpec.GenericContent("application/pdf", allowMultiple = true),
            FileChooserResolver.resolve(listOf(".pdf"), allowMultiple = true),
        )
    }

    @Test
    fun `empty wildcard or mixed non-visual types fall back to wildcard GenericContent`() {
        assertEquals(
            FileChooserSpec.GenericContent("*/*", allowMultiple = false),
            FileChooserResolver.resolve(emptyList(), allowMultiple = false),
        )
        assertEquals(
            FileChooserSpec.GenericContent("*/*", allowMultiple = true),
            FileChooserResolver.resolve(listOf("*/*"), allowMultiple = true),
        )
        assertEquals(
            FileChooserSpec.GenericContent("*/*", allowMultiple = false),
            FileChooserResolver.resolve(listOf("image/*", "application/pdf"), allowMultiple = false),
        )
    }

    @Test
    fun `supportsCameraCapture matches still-image, mixed visual, and wildcard chooser specs`() {
        assertTrue(FileChooserResolver.supportsCameraCapture(FileChooserResolver.resolve(listOf("image/*"), allowMultiple = false)))
        assertFalse(FileChooserResolver.supportsCameraCapture(FileChooserResolver.resolve(listOf("video/*"), allowMultiple = false)))
        assertTrue(FileChooserResolver.supportsCameraCapture(FileChooserResolver.resolve(listOf("image/*", "video/*"), allowMultiple = false)))
        assertTrue(FileChooserResolver.supportsCameraCapture(FileChooserResolver.resolve(listOf("*/*"), allowMultiple = false)))
        assertFalse(FileChooserResolver.supportsCameraCapture(FileChooserResolver.resolve(listOf("application/pdf"), allowMultiple = false)))
    }
}
