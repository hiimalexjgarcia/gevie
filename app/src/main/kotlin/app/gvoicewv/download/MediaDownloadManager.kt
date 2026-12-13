package app.gvoicewv.download

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import androidx.core.net.toUri
import app.gvoicewv.web.OriginPolicy
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

enum class DownloadFailureReason {
    TOO_LARGE,
    FAILED,
}

sealed interface DownloadEvent {
    data class Started(val fileName: String) : DownloadEvent
    data class Saved(val contentUri: Uri, val fileName: String, val mimeType: String) : DownloadEvent
    data class Failed(val reason: DownloadFailureReason) : DownloadEvent
}

/**
 * Coordinates authenticated `https:` downloads via Android [DownloadManager] and streams
 * `blob:` / `data:` downloads into [MediaStore.Downloads] off the main thread.
 */
class MediaDownloadManager(
    private val appContext: Context,
    private val onEvent: (DownloadEvent) -> Unit,
) {
    private data class ActiveTransfer(
        val uri: Uri,
        val outputStream: OutputStream,
        val fileName: String,
        val mimeType: String,
        var bytesWritten: Long = 0L,
        var expectedNextIndex: Int = 0,
    )

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeTransfers = mutableMapOf<String, ActiveTransfer>()

    @Volatile
    private var isClosed = false

    fun enqueueHttpsDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        if (isClosed) return

        val fileName = DownloadFilenameResolver.resolve(url, contentDisposition, mimeType)
        val resolvedMime = DownloadFilenameResolver.inferMimeType(fileName, mimeType)

        val enqueueResult = runCatching {
            val request = DownloadManager.Request(url.toUri()).apply {
                setTitle(fileName)
                setMimeType(resolvedMime)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                if (OriginPolicy.shouldAttachSessionCookies(url)) {
                    val cookies = CookieManager.getInstance().getCookie(url)
                    if (!cookies.isNullOrBlank()) {
                        addRequestHeader("Cookie", cookies)
                    }
                    addRequestHeader("Referer", "${OriginPolicy.VOICE_ORIGIN}/")
                }
                if (!userAgent.isNullOrBlank()) {
                    addRequestHeader("User-Agent", userAgent)
                }
            }
            val downloadManager = appContext.getSystemService(DownloadManager::class.java)
                ?: error("DownloadManager unavailable")
            downloadManager.enqueue(request)
        }

        enqueueResult
            .onSuccess { emitEvent(DownloadEvent.Started(fileName)) }
            .onFailure { err ->
                Log.w(TAG, "enqueueHttpsDownload failed: ${err::class.java.simpleName}: ${err.message}")
                emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            }
    }

    fun handleBridgeAction(action: DownloadBridgeAction) {
        if (isClosed) return
        runCatching {
            executor.execute {
                if (isClosed) return@execute
                when (action) {
                    is DownloadBridgeAction.Start -> handleStart(action)
                    is DownloadBridgeAction.Chunk -> handleChunk(action)
                    is DownloadBridgeAction.Finish -> handleFinish(action.transferId)
                    is DownloadBridgeAction.Abort -> handleAbort(action.transferId, action.reason)
                }
            }
        }
    }

    fun saveDataUri(
        dataUri: String,
        contentDisposition: String?,
        fallbackMimeType: String?,
    ) {
        if (isClosed) return
        runCatching {
            executor.execute {
                if (isClosed) return@execute
                writeDataUriInternal(dataUri, contentDisposition, fallbackMimeType)
            }
        }
    }

    fun close() {
        if (isClosed) return
        isClosed = true
        runCatching {
            executor.execute { abortAllTransfers() }
            executor.shutdown()
        }
    }

    private fun handleStart(action: DownloadBridgeAction.Start) {
        activeTransfers.remove(action.transferId)?.let { cleanupTransfer(it) }

        val fileName = DownloadFilenameResolver.sanitizeFileName(action.fileName, action.mimeType)
        val mimeType = DownloadFilenameResolver.inferMimeType(fileName, action.mimeType)
        val pending = createPendingDownload(fileName, mimeType)
        if (pending == null) {
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            return
        }

        val (uri, stream) = pending
        activeTransfers[action.transferId] = ActiveTransfer(
            uri = uri,
            outputStream = stream,
            fileName = fileName,
            mimeType = mimeType,
        )
    }

    private fun handleChunk(action: DownloadBridgeAction.Chunk) {
        val transfer = activeTransfers[action.transferId] ?: return
        if (transfer.expectedNextIndex != action.index) {
            Log.w(TAG, "chunk index mismatch: expected=${transfer.expectedNextIndex} actual=${action.index}")
            abortActiveTransfer(action.transferId, DownloadFailureReason.FAILED)
            return
        }

        val decoded = try {
            Base64.decode(action.dataBase64, Base64.DEFAULT)
        } catch (err: IllegalArgumentException) {
            Log.w(TAG, "chunk decode failed: ${err::class.java.simpleName}")
            abortActiveTransfer(action.transferId, DownloadFailureReason.FAILED)
            return
        }

        if (transfer.bytesWritten + decoded.size > DownloadBridgeParser.MAX_DOWNLOAD_BYTES) {
            Log.w(TAG, "chunk exceeded max download size")
            abortActiveTransfer(action.transferId, DownloadFailureReason.TOO_LARGE)
            return
        }

        val writeResult = runCatching {
            transfer.outputStream.write(decoded)
            transfer.bytesWritten += decoded.size
            transfer.expectedNextIndex += 1
        }

        writeResult.onFailure { err ->
            Log.w(TAG, "chunk write failed: ${err::class.java.simpleName}: ${err.message}")
            abortActiveTransfer(action.transferId, DownloadFailureReason.FAILED)
        }
    }

    private fun handleFinish(transferId: String) {
        val transfer = activeTransfers.remove(transferId) ?: return
        val closeResult = runCatching {
            transfer.outputStream.flush()
            transfer.outputStream.close()
        }

        closeResult.onFailure { err ->
            Log.w(TAG, "finish close failed: ${err::class.java.simpleName}: ${err.message}")
            runCatching { appContext.contentResolver.delete(transfer.uri, null, null) }
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            return
        }

        finalizePendingDownload(transfer.uri)
        emitEvent(
            DownloadEvent.Saved(
                contentUri = transfer.uri,
                fileName = transfer.fileName,
                mimeType = transfer.mimeType,
            ),
        )
    }

    private fun handleAbort(transferId: String, reason: String) {
        val failureReason = if (reason == "too_large") {
            DownloadFailureReason.TOO_LARGE
        } else {
            DownloadFailureReason.FAILED
        }
        Log.w(TAG, "bridge abort: reason=$failureReason")
        activeTransfers.remove(transferId)?.let { cleanupTransfer(it) }
        emitEvent(DownloadEvent.Failed(failureReason))
    }

    private fun writeDataUriInternal(
        dataUri: String,
        contentDisposition: String?,
        fallbackMimeType: String?,
    ) {
        if (!dataUri.startsWith("data:", ignoreCase = true)) {
            Log.w(TAG, "dataUri failed: missing data scheme")
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            return
        }
        val commaIdx = dataUri.indexOf(',')
        if (commaIdx <= 5) {
            Log.w(TAG, "dataUri failed: missing metadata comma")
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            return
        }

        val meta = dataUri.substring(5, commaIdx)
        val lowerMeta = meta.lowercase(Locale.ROOT)
        if (!lowerMeta.endsWith(";base64") && lowerMeta != "base64") {
            Log.w(TAG, "dataUri failed: non-base64 payload")
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            return
        }

        val encodedLength = dataUri.length - (commaIdx + 1)
        if (encodedLength > MAX_DATA_URI_ENCODED_CHARS) {
            Log.w(TAG, "dataUri failed: encoded payload exceeds limit")
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.TOO_LARGE))
            return
        }

        val decoded = try {
            Base64.decode(dataUri.substring(commaIdx + 1), Base64.DEFAULT)
        } catch (err: IllegalArgumentException) {
            Log.w(TAG, "dataUri decode failed: ${err::class.java.simpleName}")
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            return
        }

        if (decoded.size.toLong() > DownloadBridgeParser.MAX_DOWNLOAD_BYTES) {
            Log.w(TAG, "dataUri failed: decoded size exceeds limit")
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.TOO_LARGE))
            return
        }

        val rawMime = meta
            .substring(0, meta.length - if (lowerMeta.endsWith(";base64")) 7 else 6)
            .substringBefore(';')
            .trim()
            .takeIf { it.isNotEmpty() }
            ?: fallbackMimeType

        val fileName = DownloadFilenameResolver.resolve(null, contentDisposition, rawMime)
        val resolvedMime = DownloadFilenameResolver.inferMimeType(fileName, rawMime)
        val pending = createPendingDownload(fileName, resolvedMime)
        if (pending == null) {
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            return
        }

        val (uri, stream) = pending
        val writeResult = runCatching {
            stream.use { output ->
                output.write(decoded)
                output.flush()
            }
        }

        writeResult.onFailure { err ->
            Log.w(TAG, "dataUri write failed: ${err::class.java.simpleName}: ${err.message}")
            runCatching { appContext.contentResolver.delete(uri, null, null) }
            emitEvent(DownloadEvent.Failed(DownloadFailureReason.FAILED))
            return
        }

        finalizePendingDownload(uri)
        emitEvent(DownloadEvent.Saved(uri, fileName, resolvedMime))
    }

    private fun createPendingDownload(fileName: String, mimeType: String): Pair<Uri, OutputStream>? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val resolver = appContext.contentResolver
        val uri = runCatching {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.onFailure { err ->
            Log.w(TAG, "MediaStore insert failed: ${err::class.java.simpleName}: ${err.message}")
        }.getOrNull() ?: return null

        val stream = runCatching {
            resolver.openOutputStream(uri)
        }.onFailure { err ->
            Log.w(TAG, "openOutputStream failed: ${err::class.java.simpleName}: ${err.message}")
        }.getOrNull()

        if (stream == null) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }

        return uri to stream
    }

    private fun finalizePendingDownload(uri: Uri) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        runCatching {
            appContext.contentResolver.update(uri, values, null, null)
        }
    }

    private fun abortActiveTransfer(transferId: String, reason: DownloadFailureReason) {
        activeTransfers.remove(transferId)?.let { cleanupTransfer(it) }
        emitEvent(DownloadEvent.Failed(reason))
    }

    private fun cleanupTransfer(transfer: ActiveTransfer) {
        runCatching { transfer.outputStream.close() }
        runCatching { appContext.contentResolver.delete(transfer.uri, null, null) }
    }

    private fun abortAllTransfers() {
        val entries = activeTransfers.values.toList()
        activeTransfers.clear()
        for (transfer in entries) {
            cleanupTransfer(transfer)
        }
    }

    private fun emitEvent(event: DownloadEvent) {
        mainHandler.post {
            if (!isClosed) {
                onEvent(event)
            }
        }
    }

    companion object {
        private const val TAG = "GVoiceDownload"
        private const val MAX_DATA_URI_ENCODED_CHARS = 35_000_000
    }
}
