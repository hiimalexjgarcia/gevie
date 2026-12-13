package app.gvoicewv

import android.net.Uri
import android.webkit.ValueCallback
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import app.gvoicewv.web.FileChooserSpec
import app.gvoicewv.web.VisualMediaFilter

/**
 * Owns the Activity result launchers and pending callback for `<input type="file">` requests
 * from the embedded WebView, routing media filters to Android Photo Picker and other MIME filters
 * to document `GetContent` pickers.
 */
internal class FileChooserLauncher(
    activity: ComponentActivity,
    private val onUnavailable: () -> Unit,
) {
    private var pendingCallback: ValueCallback<Array<Uri>>? = null

    private val pickSingleVisualMedia =
        activity.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            deliverResult(if (uri != null) arrayOf(uri) else null)
        }

    private val pickMultipleVisualMedia =
        activity.registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
            deliverResult(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
        }

    private val getSingleContent =
        activity.registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            deliverResult(if (uri != null) arrayOf(uri) else null)
        }

    private val getMultipleContents =
        activity.registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
            deliverResult(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
        }

    fun launch(
        callback: ValueCallback<Array<Uri>>,
        spec: FileChooserSpec,
    ): Boolean {
        cancelPending()
        pendingCallback = callback

        val launched = runCatching {
            when (spec) {
                is FileChooserSpec.VisualMedia -> {
                    val mediaType = when (spec.filter) {
                        VisualMediaFilter.IMAGE_ONLY -> ActivityResultContracts.PickVisualMedia.ImageOnly
                        VisualMediaFilter.VIDEO_ONLY -> ActivityResultContracts.PickVisualMedia.VideoOnly
                        VisualMediaFilter.IMAGE_AND_VIDEO -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
                    }
                    val request = PickVisualMediaRequest(mediaType)
                    if (spec.allowMultiple) {
                        pickMultipleVisualMedia.launch(request)
                    } else {
                        pickSingleVisualMedia.launch(request)
                    }
                }

                is FileChooserSpec.GenericContent -> {
                    if (spec.allowMultiple) {
                        getMultipleContents.launch(spec.mimeType)
                    } else {
                        getSingleContent.launch(spec.mimeType)
                    }
                }
            }
        }.isSuccess

        if (!launched) {
            pendingCallback = null
            onUnavailable()
        }
        return launched
    }

    fun cancelPending() {
        pendingCallback?.onReceiveValue(null)
        pendingCallback = null
    }

    private fun deliverResult(uris: Array<Uri>?) {
        val callback = pendingCallback ?: return
        pendingCallback = null
        callback.onReceiveValue(uris)
    }
}
