package app.gvoicewv.notification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.webkit.CookieManager
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import app.gvoicewv.R
import app.gvoicewv.account.Account
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import kotlin.math.min

/**
 * Builds circular notification icons and adaptive-bitmap bubble/shortcut icons from contact
 * photos, remote Google Voice avatars, or deterministic sender initials.
 */
internal object NotificationAvatarFactory {

    data class AvatarIcons(
        val circular: IconCompat,
        val adaptive: IconCompat,
    )

    private const val CIRCULAR_SIZE_PX = 128
    private const val ADAPTIVE_SIZE_PX = 192
    private const val ADAPTIVE_PHOTO_INSET_PX = 24
    private const val DEFAULT_BORDER_COLOR = 0xFF1F1B2E.toInt()
    private const val MIN_PHOTO_DIMENSION_PX = 16
    private const val MAX_AVATAR_BYTES = 512 * 1024
    private const val HTTP_TIMEOUT_MS = 2_000
    private const val MAX_REDIRECTS = 2
    private const val CACHE_TTL_MS = 30L * 60L * 1000L
    private const val MAX_WEB_CACHE = 64

    private data class WebCacheEntry(
        val icons: AvatarIcons?,
        val cachedAtMs: Long,
    )

    private val webCacheLock = Any()
    private val webCache = object : LinkedHashMap<String, WebCacheEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WebCacheEntry>?): Boolean =
            size > MAX_WEB_CACHE
    }

    fun createFromBitmap(source: Bitmap): AvatarIcons {
        val circular = Bitmap.createBitmap(CIRCULAR_SIZE_PX, CIRCULAR_SIZE_PX, Bitmap.Config.ARGB_8888)
        val circularCanvas = Canvas(circular)
        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        circularCanvas.drawARGB(0, 0, 0, 0)
        circularCanvas.drawCircle(
            CIRCULAR_SIZE_PX / 2f,
            CIRCULAR_SIZE_PX / 2f,
            CIRCULAR_SIZE_PX / 2f,
            circlePaint,
        )
        circlePaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        drawCenterCropped(
            canvas = circularCanvas,
            source = source,
            dstRect = Rect(0, 0, CIRCULAR_SIZE_PX, CIRCULAR_SIZE_PX),
            paint = circlePaint,
        )

        val adaptive = Bitmap.createBitmap(ADAPTIVE_SIZE_PX, ADAPTIVE_SIZE_PX, Bitmap.Config.ARGB_8888)
        val adaptiveCanvas = Canvas(adaptive)
        adaptiveCanvas.drawColor(sampleBorderColor(source))
        val adaptivePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        drawCenterCropped(
            canvas = adaptiveCanvas,
            source = source,
            dstRect = Rect(
                ADAPTIVE_PHOTO_INSET_PX,
                ADAPTIVE_PHOTO_INSET_PX,
                ADAPTIVE_SIZE_PX - ADAPTIVE_PHOTO_INSET_PX,
                ADAPTIVE_SIZE_PX - ADAPTIVE_PHOTO_INSET_PX,
            ),
            paint = adaptivePaint,
        )

        return AvatarIcons(
            circular = IconCompat.createWithBitmap(circular),
            adaptive = IconCompat.createWithAdaptiveBitmap(adaptive),
        )
    }

    fun createAdaptiveFallbackIcon(context: Context, senderName: String): IconCompat {
        val bitmap = Bitmap.createBitmap(ADAPTIVE_SIZE_PX, ADAPTIVE_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(BubbleAvatarPolicy.deterministicAvatarColor(senderName))

        val initials = BubbleAvatarPolicy.extractAvatarInitials(senderName)
        if (initials != null) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
                textSize = if (initials.length > 1) 54f else 64f
            }
            val fm = textPaint.fontMetrics
            val centerY = (ADAPTIVE_SIZE_PX / 2f) - ((fm.ascent + fm.descent) / 2f)
            canvas.drawText(initials, ADAPTIVE_SIZE_PX / 2f, centerY, textPaint)
        } else {
            val drawable = ContextCompat.getDrawable(context, R.drawable.ic_shortcut_messages)?.mutate()
            if (drawable != null) {
                drawable.setBounds(36, 36, 156, 156)
                drawable.draw(canvas)
            }
        }

        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }

    fun fetchWebAvatarIcons(rawUrl: String?, accountId: String?): AvatarIcons? {
        val normalizedUrl = BubbleAvatarPolicy.normalizeAvatarUrl(rawUrl) ?: return null
        val cacheKey = "${accountId.orEmpty()}|$normalizedUrl"
        val now = System.currentTimeMillis()
        synchronized(webCacheLock) {
            val cached = webCache[cacheKey]
            if (cached != null && now - cached.cachedAtMs < CACHE_TTL_MS) {
                return cached.icons
            }
        }

        val fetched = runCatching { downloadAndConvert(normalizedUrl, accountId) }.getOrNull()
        synchronized(webCacheLock) {
            webCache[cacheKey] = WebCacheEntry(icons = fetched, cachedAtMs = now)
        }
        return fetched
    }

    private fun downloadAndConvert(initialUrl: String, accountId: String?): AvatarIcons? {
        var currentUrl = initialUrl
        for (attempt in 0..MAX_REDIRECTS) {
            val connection = (URL(currentUrl).openConnection() as? HttpURLConnection) ?: return null
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = HTTP_TIMEOUT_MS
                connection.readTimeout = HTTP_TIMEOUT_MS
                connection.instanceFollowRedirects = false
                attachCookieHeaderIfGoogleHost(connection, currentUrl, accountId)

                val code = connection.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 ||
                    code == 308
                ) {
                    if (attempt == MAX_REDIRECTS) return null
                    val location = connection.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty()) return null
                    val resolvedLocation = runCatching {
                        URL(URL(currentUrl), location).toString()
                    }.getOrNull() ?: return null
                    currentUrl = BubbleAvatarPolicy.normalizeAvatarUrl(resolvedLocation) ?: return null
                    continue
                }

                if (code !in 200..299) return null
                val bytes = connection.inputStream.use { readBounded(it, MAX_AVATAR_BYTES) } ?: return null
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                return try {
                    if (decoded.width < MIN_PHOTO_DIMENSION_PX || decoded.height < MIN_PHOTO_DIMENSION_PX) {
                        null
                    } else {
                        createFromBitmap(decoded)
                    }
                } finally {
                    decoded.recycle()
                }
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun attachCookieHeaderIfGoogleHost(
        connection: HttpURLConnection,
        url: String,
        accountId: String?,
    ) {
        val host = runCatching { URI(url).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return
        if (!host.endsWith(".google.com") && !host.endsWith(".googleusercontent.com")) return
        val cookie = runCatching {
            val cookieManager = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance()
                    .getOrCreateProfile(Account.profileNameFor(accountId ?: Account.DEFAULT_ID))
                    .getCookieManager()
            } else {
                CookieManager.getInstance()
            }
            cookieManager.getCookie(url)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        connection.setRequestProperty("Cookie", cookie)
    }

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val buffer = ByteArray(8 * 1024)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun drawCenterCropped(
        canvas: Canvas,
        source: Bitmap,
        dstRect: Rect,
        paint: Paint,
    ) {
        val w = source.width
        val h = source.height
        val minSide = min(w, h)
        val left = (w - minSide) / 2
        val top = (h - minSide) / 2
        val srcRect = Rect(left, top, left + minSide, top + minSide)
        canvas.drawBitmap(source, srcRect, dstRect, paint)
    }

    private fun sampleBorderColor(source: Bitmap): Int {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return DEFAULT_BORDER_COLOR
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0L

        fun accumulate(pixel: Int) {
            if (Color.alpha(pixel) < 128) return
            sumR += Color.red(pixel)
            sumG += Color.green(pixel)
            sumB += Color.blue(pixel)
            count++
        }

        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = (h / 16).coerceAtLeast(1)
        var x = 0
        while (x < w) {
            accumulate(source.getPixel(x, 0))
            accumulate(source.getPixel(x, h - 1))
            x += stepX
        }
        var y = 1
        while (y < h - 1) {
            accumulate(source.getPixel(0, y))
            accumulate(source.getPixel(w - 1, y))
            y += stepY
        }

        if (count == 0L) return DEFAULT_BORDER_COLOR
        return Color.rgb(
            (sumR / count).toInt(),
            (sumG / count).toInt(),
            (sumB / count).toInt(),
        )
    }
}
