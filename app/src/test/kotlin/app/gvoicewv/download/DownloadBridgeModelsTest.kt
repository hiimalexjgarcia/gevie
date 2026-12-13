package app.gvoicewv.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadBridgeModelsTest {

    @Test
    fun `parse start chunk finish and abort messages`() {
        val start = DownloadBridgeParser.parse(
            """{"type":"start","transferId":"dl-1","fileName":"voicemail.mp3","mimeType":"audio/mpeg","totalBytes":2048}""",
        ) as DownloadBridgeAction.Start
        assertEquals("dl-1", start.transferId)
        assertEquals("voicemail.mp3", start.fileName)
        assertEquals("audio/mpeg", start.mimeType)
        assertEquals(2048L, start.totalBytes)

        val chunk = DownloadBridgeParser.parse(
            """{"type":"chunk","transferId":"dl-1","index":0,"dataBase64":"SGVsbG8="}""",
        ) as DownloadBridgeAction.Chunk
        assertEquals("dl-1", chunk.transferId)
        assertEquals(0, chunk.index)
        assertEquals("SGVsbG8=", chunk.dataBase64)

        val finish = DownloadBridgeParser.parse(
            """{"type":"finish","transferId":"dl-1"}""",
        ) as DownloadBridgeAction.Finish
        assertEquals("dl-1", finish.transferId)

        val abort = DownloadBridgeParser.parse(
            """{"type":"abort","transferId":"dl-1","reason":"too_large"}""",
        ) as DownloadBridgeAction.Abort
        assertEquals("dl-1", abort.transferId)
        assertEquals("too_large", abort.reason)
    }

    @Test
    fun `parser rejects oversized negative or malformed payloads`() {
        assertNull(DownloadBridgeParser.parse(""))
        assertNull(DownloadBridgeParser.parse("not json"))
        assertNull(DownloadBridgeParser.parse("""{"type":"start","fileName":"missingId.mp3","totalBytes":10}"""))
        assertNull(
            DownloadBridgeParser.parse(
                """{"type":"start","transferId":"dl-1","totalBytes":${DownloadBridgeParser.MAX_DOWNLOAD_BYTES + 1}}""",
            ),
        )
        assertNull(DownloadBridgeParser.parse("""{"type":"start","transferId":"dl-1","totalBytes":-1}"""))
        assertNull(DownloadBridgeParser.parse("""{"type":"chunk","transferId":"dl-1","index":-1,"dataBase64":"AA=="}"""))
        assertNull(DownloadBridgeParser.parse("""{"type":"chunk","transferId":"dl-1","index":0,"dataBase64":""}"""))
        assertNull(DownloadBridgeParser.parse("""{"type":"unknown","transferId":"dl-1"}"""))
    }

    @Test
    fun `filename resolver prefers RFC 5987 filename star then quoted filename then URL`() {
        assertEquals(
            "Voice Note+.mp3",
            DownloadFilenameResolver.resolve(
                url = "https://voice.google.com/u/0/download",
                contentDisposition = "attachment; filename=\"fallback.mp3\"; filename*=UTF-8''Voice%20Note%2B.mp3",
                mimeType = "audio/mpeg",
            ),
        )

        assertEquals(
            "voicemail_123.mp3",
            DownloadFilenameResolver.resolve(
                url = "https://voice.google.com/u/0/download",
                contentDisposition = "attachment; filename=\"voicemail_123.mp3\"",
                mimeType = "audio/mpeg",
            ),
        )

        assertEquals(
            "mms_photo.jpg",
            DownloadFilenameResolver.resolve(
                url = "https://voice.google.com/media/mms_photo.jpg?authuser=0",
                contentDisposition = null,
                mimeType = "image/jpeg",
            ),
        )

        assertEquals(
            "gevie-download.mp3",
            DownloadFilenameResolver.resolve(
                url = "https://voice.google.com/u/0/download",
                contentDisposition = null,
                mimeType = "audio/mpeg",
            ),
        )
    }

    @Test
    fun `sanitizeFileName blocks path traversal appends MIME extension and clamps length`() {
        assertEquals(
            "passwd.mp3",
            DownloadFilenameResolver.sanitizeFileName("../../etc/passwd", "audio/mpeg"),
        )
        assertEquals(
            "msg_1_2_.png",
            DownloadFilenameResolver.sanitizeFileName("msg:1*2?.png", "image/png"),
        )
        assertEquals(
            "gevie-download.wav",
            DownloadFilenameResolver.sanitizeFileName("...", "audio/wav"),
        )

        val longName = "a".repeat(150) + ".mp3"
        val sanitizedLong = DownloadFilenameResolver.sanitizeFileName(longName, "audio/mpeg")
        assertTrue(sanitizedLong.length <= 120)
        assertTrue(sanitizedLong.endsWith(".mp3"))
    }

    @Test
    fun `inferMimeType uses explicit non-generic MIME or filename extension fallback`() {
        assertEquals(
            "audio/mpeg",
            DownloadFilenameResolver.inferMimeType("note.bin", "audio/mpeg; charset=utf-8"),
        )
        assertEquals(
            "audio/mpeg",
            DownloadFilenameResolver.inferMimeType("voicemail.mp3", "application/octet-stream"),
        )
        assertEquals(
            "image/jpeg",
            DownloadFilenameResolver.inferMimeType("photo.jpg", null),
        )
        assertEquals(
            "application/zip",
            DownloadFilenameResolver.inferMimeType("attachments.zip", null),
        )
        assertEquals(
            "application/octet-stream",
            DownloadFilenameResolver.inferMimeType("archive.unknown", null),
        )
    }

    @Test
    fun `resolve and sanitize handle zip attachments and vcard exports without extensions`() {
        assertEquals(
            "attachments.zip",
            DownloadFilenameResolver.sanitizeFileName("attachments", "application/zip"),
        )
        assertEquals(
            "attachment.vcf",
            DownloadFilenameResolver.sanitizeFileName("attachment", "text/vcard"),
        )
        assertEquals(
            "attachment.vcf",
            DownloadFilenameResolver.sanitizeFileName("attachment", "text/x-vcard"),
        )
    }
}
