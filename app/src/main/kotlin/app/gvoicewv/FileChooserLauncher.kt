package app.gvoicewv

import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.ValueCallback
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import app.gvoicewv.web.FileChooserResolver
import app.gvoicewv.web.FileChooserSpec
import app.gvoicewv.web.VisualMediaFilter
import java.io.File

/**
 * Owns the Activity result launchers and pending callback for `<input type="file">` requests
 * from the embedded WebView, routing media filters to Android Photo Picker, optional camera
 * photo capture (`TakePicture` via [FileProvider]), and generic MIME filters to `GetContent`.
 */
internal class FileChooserLauncher(
    private val activity: ComponentActivity,
    private val onUnavailable: () -> Unit = {},
    private val onRequestMediaSource: ((FileChooserSpec) -> Unit)? = null,
) {
    private var pendingCallback: ValueCallback<Array<Uri>>? = null
    private var pendingSpec: FileChooserSpec? = null
    private var pendingCameraFile: File? = null
    private var pendingCameraUri: Uri? = null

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

    private val takePicture =
        activity.registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
            val uri = pendingCameraUri
            val file = pendingCameraFile
            pendingCameraUri = null
            pendingCameraFile = null
            if (saved && uri != null) {
                deliverResult(arrayOf(uri))
            } else {
                runCatching { file?.delete() }
                deliverResult(null)
            }
        }

    fun launch(
        callback: ValueCallback<Array<Uri>>,
        spec: FileChooserSpec,
    ): Boolean {
        cancelPending()
        pendingCallback = callback
        pendingSpec = spec

        val chooserPrompt = onRequestMediaSource
        if (chooserPrompt != null && hasCameraHardware() && FileChooserResolver.supportsCameraCapture(spec)) {
            chooserPrompt(spec)
            return true
        }

        return launchLibrary()
    }

    fun launchCamera(): Boolean {
        if (pendingCallback == null) return false
        pendingSpec = null

        val capturePair = createCameraCaptureTarget()
        if (capturePair == null) {
            cancelPending()
            onUnavailable()
            return false
        }
        val (file, uri) = capturePair
        pendingCameraFile = file
        pendingCameraUri = uri

        val launched = runCatching { takePicture.launch(uri) }.isSuccess
        if (!launched) {
            pendingCameraFile = null
            pendingCameraUri = null
            runCatching { file.delete() }
            cancelPending()
            onUnavailable()
        }
        return launched
    }

    fun launchLibrary(): Boolean {
        val spec = pendingSpec
        if (pendingCallback == null || spec == null) return false
        pendingSpec = null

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
            cancelPending()
            onUnavailable()
        }
        return launched
    }

    fun cancelPending() {
        pendingSpec = null
        pendingCameraUri = null
        runCatching { pendingCameraFile?.delete() }
        pendingCameraFile = null
        pendingCallback?.onReceiveValue(null)
        pendingCallback = null
    }

    private fun deliverResult(uris: Array<Uri>?) {
        pendingSpec = null
        val callback = pendingCallback ?: return
        pendingCallback = null
        callback.onReceiveValue(uris)
    }

    private fun hasCameraHardware(): Boolean =
        activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    private fun createCameraCaptureTarget(): Pair<File, Uri>? =
        runCatching {
            val dir = File(activity.cacheDir, CAMERA_CAPTURE_DIR).apply { mkdirs() }
            pruneStaleCaptures(dir)
            val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
            val authority = "${activity.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(activity, authority, file)
            file to uri
        }.getOrNull()

    private fun pruneStaleCaptures(dir: File) {
        val cutoff = System.currentTimeMillis() - CAPTURE_TTL_MS
        dir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    private companion object {
        const val CAMERA_CAPTURE_DIR = "camera_captures"
        const val CAPTURE_TTL_MS = 24L * 60L * 60L * 1000L
    }
}
