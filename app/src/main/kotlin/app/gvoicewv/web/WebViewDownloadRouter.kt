package app.gvoicewv.web

import app.gvoicewv.download.DownloadFilenameResolver
import app.gvoicewv.download.MediaDownloadManager
import org.json.JSONObject

/**
 * Routes a WebView download to the right sink:
 * - `blob:` URLs are exported in-page via the injected `window.__gvoiceWvExportBlob` helper;
 * - `data:` URIs are saved directly through [MediaDownloadManager];
 * - `http(s)` URLs on an allowed origin are enqueued through Android's DownloadManager.
 *
 * Requests that are not from an active Voice page (or that classify to a disallowed origin)
 * are ignored.
 */
internal class WebViewDownloadRouter(
    private val isVoiceActive: () -> Boolean,
    private val exportBlob: (url: String, suggestedName: String, mimeType: String) -> Unit,
    private val downloadManager: MediaDownloadManager,
) {
    fun route(
        rawUrl: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        val targetUrl = rawUrl?.trim().orEmpty()
        if (targetUrl.isEmpty()) return

        when {
            targetUrl.startsWith("blob:", ignoreCase = true) -> {
                if (!isVoiceActive()) return
                val suggestedName = if (!contentDisposition.isNullOrBlank()) {
                    DownloadFilenameResolver.resolve(null, contentDisposition, mimeType)
                } else {
                    ""
                }
                exportBlob(targetUrl, suggestedName, mimeType.orEmpty())
            }

            targetUrl.startsWith("data:", ignoreCase = true) -> {
                if (!isVoiceActive()) return
                downloadManager.saveDataUri(targetUrl, contentDisposition, mimeType)
            }

            else -> {
                val dest = OriginPolicy.classify(targetUrl)
                if (dest != OriginPolicy.Destination.VOICE_APP &&
                    dest != OriginPolicy.Destination.AUTH_OR_INFRA &&
                    dest != OriginPolicy.Destination.EXTERNAL_BROWSER
                ) {
                    return
                }
                downloadManager.enqueueHttpsDownload(
                    url = targetUrl,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    mimeType = mimeType,
                )
            }
        }
    }
}

/** Builds the JS call that asks the injected blob helper to export [url]. */
internal fun buildBlobExportJs(url: String, suggestedName: String, mimeType: String): String =
    "window.__gvoiceWvExportBlob?.(${JSONObject.quote(url)}, ${JSONObject.quote(suggestedName)}, ${JSONObject.quote(mimeType)});"