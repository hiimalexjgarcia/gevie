package app.gvoicewv

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.gvoicewv.web.ExternalIntentDispatcher
import app.gvoicewv.web.OriginPolicy

/**
 * Context-scoped helpers for sharing a downloaded file, copying text to the clipboard,
 * and opening a URL in a Custom Tab (falling back to a plain VIEW intent).
 */
internal object ShareIntents {

    fun shareFile(context: Context, contentUri: Uri, mimeType: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, contentUri)
            clipData = ClipData.newRawUri("", contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, context.getString(R.string.share_chooser_title))
        runCatching { context.startActivity(chooser) }
    }

    fun copyToClipboard(context: Context, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Google Voice Message", text))
    }

    fun openExternalUrl(context: Context, rawUrl: String) {
        val target = rawUrl.ifBlank { OriginPolicy.VOICE_HOME_URL }
        ExternalIntentDispatcher(context).openInExternalBrowser(target)
    }
}