package io.github.agaruppa.miniswiki.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.agaruppa.miniswiki.ui.zoom.ImageZoom
import io.github.agaruppa.miniswiki.zim.ArticleBlock

/** LRU-кэш декодированных картинок статей (ключ `bookId|путь записи`). */
object ZimImageCache {
    private const val MAX_BYTES = 32 * 1024 * 1024
    private const val MAX_ZOOM_BYTES = 48 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    /** Отдельный маленький кэш для картинок полноэкранного зума (полное разрешение). */
    private val zoomCache = object : LruCache<String, Bitmap>(MAX_ZOOM_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = runCatching { cache.get(key) }.getOrNull()

    fun put(key: String, bitmap: Bitmap) {
        runCatching { cache.put(key, bitmap) }
    }

    fun getZoom(key: String): Bitmap? = runCatching { zoomCache.get(key) }.getOrNull()

    fun putZoom(key: String, bitmap: Bitmap) {
        runCatching { zoomCache.put(key, bitmap) }
    }

    fun clear() {
        runCatching { cache.evictAll() }
        runCatching { zoomCache.evictAll() }
    }
}

/**
 * Декодирует байты картинки из ZIM с даунскейлом до [maxSide] по большей стороне
 * (страницы PDF приходят по 1500–2500 px — в памяти держим разумный размер).
 * Мусор/не-картинка → null.
 */
fun decodeZimBitmap(bytes: ByteArray, maxSide: Int = ImageZoom.PREVIEW_MAX_SIDE): Bitmap? {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0) return null
    val opts = BitmapFactory.Options().apply {
        inSampleSize = ImageZoom.sampleSize(width, height, maxSide)
    }
    return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
}

/**
 * Декодирует картинку для полноэкранного зума: до [ImageZoom.ZOOM_MAX_SIDE] по большей стороне
 * (страница PDF 935×1210 остаётся в оригинале). Если [preview] уже декодирован в полном
 * разрешении — возвращается он же, второй битмап не выделяется.
 */
fun decodeZimBitmapForZoom(bytes: ByteArray, preview: Bitmap?): Bitmap? {
    if (bytes.isEmpty()) return preview
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0) return preview
    val sample = ImageZoom.sampleSize(width, height, ImageZoom.ZOOM_MAX_SIDE)
    if (preview != null &&
        ImageZoom.shouldReusePreview(sample, preview.width, preview.height, width, height)
    ) {
        return preview
    }
    return decodeZimBitmap(bytes, ImageZoom.ZOOM_MAX_SIDE)
}

/**
 * Блок `ArticleBlock.Image`: байты читаются из ZIM асинхронно, пока грузится — компактный
 * placeholder, при ошибке/пустой картинке — прежняя текстовая заглушка.
 * Тап по картинке открывает полноэкранный зум-просмотр ([onOpen]).
 */
@Composable
fun ZimImageBlock(
    block: ArticleBlock.Image,
    bookId: String,
    loadImageBytes: suspend (String, String) -> ByteArray?,
    onOpen: (() -> Unit)? = null,
) {
    val key = "$bookId|${block.url}"
    var bitmap by remember(key) { mutableStateOf(ZimImageCache.get(key)) }
    var loading by remember(key) { mutableStateOf(bitmap == null) }

    LaunchedEffect(key) {
        if (bitmap != null) return@LaunchedEffect
        loading = true
        val bytes = runCatching { loadImageBytes(bookId, block.url) }.getOrNull()
        val decoded = bytes?.let { decodeZimBitmap(it) }
        if (decoded != null) ZimImageCache.put(key, decoded)
        bitmap = decoded
        loading = false
    }

    val current = bitmap
    when {
        current != null -> Image(
            bitmap = current.asImageBitmap(),
            contentDescription = block.alt ?: "",
            modifier = Modifier
                .fillMaxWidth()
                .let { base -> if (onOpen != null) base.clickable { onOpen() } else base },
            contentScale = ContentScale.FillWidth,
        )

        loading -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
            )
        }

        else -> if (!block.alt.isNullOrBlank()) {
            Text(
                text = "[Изображение: ${block.alt}]",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
