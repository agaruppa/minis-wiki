package io.github.agaruppa.miniswiki.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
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
import io.github.agaruppa.miniswiki.zim.ArticleBlock

/** LRU-кэш декодированных картинок статей (ключ `bookId|путь записи`). */
object ZimImageCache {
    private const val MAX_BYTES = 32 * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = runCatching { cache.get(key) }.getOrNull()

    fun put(key: String, bitmap: Bitmap) {
        runCatching { cache.put(key, bitmap) }
    }

    fun clear() {
        runCatching { cache.evictAll() }
    }
}

/**
 * Декодирует байты картинки из ZIM с даунскейлом до [maxSide] по большей стороне
 * (страницы PDF приходят по 1500–2500 px — в памяти держим разумный размер).
 * Мусор/не-картинка → null.
 */
fun decodeZimBitmap(bytes: ByteArray, maxSide: Int = 1600): Bitmap? {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0) return null
    var sample = 1
    var longest = maxOf(width, height)
    while (longest / 2 >= maxSide) {
        sample *= 2
        longest /= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
}

/**
 * Блок `ArticleBlock.Image`: байты читаются из ZIM асинхронно, пока грузится — компактный
 * placeholder, при ошибке/пустой картинке — прежняя текстовая заглушка.
 */
@Composable
fun ZimImageBlock(
    block: ArticleBlock.Image,
    bookId: String,
    loadImageBytes: suspend (String, String) -> ByteArray?,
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
            modifier = Modifier.fillMaxWidth(),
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
