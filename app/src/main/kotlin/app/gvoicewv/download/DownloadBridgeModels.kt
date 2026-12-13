package app.gvoicewv.download

import app.gvoicewv.web.FlatJsonParser

sealed interface DownloadBridgeAction {
    data class Start(
        val transferId: String,
        val fileName: String,
        val mimeType: String,
        val totalBytes: Long,
    ) : DownloadBridgeAction

    data class Chunk(
        val transferId: String,
        val index: Int,
        val dataBase64: String,
    ) : DownloadBridgeAction

    data class Finish(
        val transferId: String,
    ) : DownloadBridgeAction

    data class Abort(
        val transferId: String,
        val reason: String,
    ) : DownloadBridgeAction
}

/**
 * Pure-Kotlin parser for chunked `blob:` download messages posted from
 * `https://voice.google.com`. Avoids `org.json.JSONObject` so unit tests run on plain JVM.
 */
object DownloadBridgeParser {
    const val MAX_DOWNLOAD_BYTES: Long = 25L * 1024L * 1024L
    const val MAX_MESSAGE_LENGTH: Int = 512 * 1024

    private const val MAX_TRANSFER_ID_LENGTH = 100
    private const val MAX_FILE_NAME_LENGTH = 200
    private const val MAX_MIME_LENGTH = 120
    private const val MAX_REASON_LENGTH = 200

    fun parse(rawJson: String): DownloadBridgeAction? {
        if (rawJson.isBlank() || rawJson.length > MAX_MESSAGE_LENGTH) return null
        val fields = FlatJsonParser.parseObject(rawJson) ?: return null

        val transferId = (fields["transferId"] as? String)
            ?.trim()
            ?.take(MAX_TRANSFER_ID_LENGTH)
            .orEmpty()
        if (transferId.isBlank()) return null

        return when (fields["type"] as? String) {
            "start" -> {
                val totalBytes = fields["totalBytes"] as? Long ?: return null
                if (totalBytes < 0L || totalBytes > MAX_DOWNLOAD_BYTES) return null

                val fileName = (fields["fileName"] as? String)
                    .orEmpty()
                    .trim()
                    .take(MAX_FILE_NAME_LENGTH)
                val mimeType = (fields["mimeType"] as? String)
                    .orEmpty()
                    .trim()
                    .take(MAX_MIME_LENGTH)

                DownloadBridgeAction.Start(
                    transferId = transferId,
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = totalBytes,
                )
            }

            "chunk" -> {
                val rawIndex = fields["index"] as? Long ?: return null
                if (rawIndex < 0L || rawIndex > Int.MAX_VALUE.toLong()) return null
                val dataBase64 = fields["dataBase64"] as? String ?: return null
                if (dataBase64.isEmpty()) return null

                DownloadBridgeAction.Chunk(
                    transferId = transferId,
                    index = rawIndex.toInt(),
                    dataBase64 = dataBase64,
                )
            }

            "finish" -> DownloadBridgeAction.Finish(transferId = transferId)

            "abort" -> {
                val reason = (fields["reason"] as? String)
                    .orEmpty()
                    .trim()
                    .take(MAX_REASON_LENGTH)
                DownloadBridgeAction.Abort(transferId = transferId, reason = reason)
            }

            else -> null
        }
    }
}
