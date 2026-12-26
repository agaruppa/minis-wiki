package io.github.agaruppa.miniswiki.ui.zoom

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.agaruppa.miniswiki.ui.ZimImageCache
import io.github.agaruppa.miniswiki.ui.decodeZimBitmapForZoom
import io.github.agaruppa.miniswiki.zim.ArticleBlock

/**
 * Полноэкранный просмотр картинки статьи: pinch-to-zoom (1x–5x), перетаскивание увеличенной,
 * double-tap (зум 2.5x / сброс), свайп влево-вправо между страницами статьи при масштабе 1,
 * закрытие крестиком или кнопкой Back.
 */
@Composable
fun ZoomImageViewer(
    bookId: String,
    images: List<ArticleBlock.Image>,
    startIndex: Int,
    loadImageBytes: suspend (String, String) -> ByteArray?,
    onClose: () -> Unit,
) {
    if (images.isEmpty()) return
    var index by remember(startIndex) { mutableIntStateOf(startIndex.coerceIn(images.indices)) }
    val image = images.getOrNull(index) ?: return
    val key = "$bookId|${image.url}"

    BackHandler(onBack = onClose)

    var bitmap: Bitmap? by remember(key) {
        mutableStateOf(ZimImageCache.getZoom(key) ?: ZimImageCache.get(key))
    }
    var loading by remember(key) { mutableStateOf(bitmap == null) }

    LaunchedEffect(key) {
        val preview = ZimImageCache.get(key)
        val cachedZoom = ZimImageCache.getZoom(key)
        if (cachedZoom != null) {
            bitmap = cachedZoom
            loading = false
            return@LaunchedEffect
        }
        val bytes = runCatching { loadImageBytes(bookId, image.url) }.getOrNull()
        if (bytes != null) {
            val hi = runCatching { decodeZimBitmapForZoom(bytes, preview) }.getOrNull()
            if (hi != null) {
                // Превью уже в полном разрешении → второй битмап не нужен и не кэшируется.
                if (preview == null || hi !== preview) ZimImageCache.putZoom(key, hi)
                bitmap = hi
            }
        }
        loading = false
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val density = LocalDensity.current
        val viewportW = with(density) { maxWidth.toPx() }
        val viewportH = with(density) { maxHeight.toPx() }
        val current = bitmap
        val base = remember(current, viewportW, viewportH) {
            current?.let { ImageZoom.fitSize(it.width, it.height, viewportW, viewportH) }
                ?: (viewportW to viewportH)
        }
        val baseW = base.first
        val baseH = base.second
        val pageThresholdPx = with(density) { 72.dp.toPx() }
        val doubleTapSlopPx = with(density) { 80.dp.toPx() }

        var zoom by remember(key) { mutableStateOf(ZoomState()) }

        if (current == null) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = Color.White,
                )
            } else {
                Text(
                    text = image.alt ?: "Не удалось открыть изображение",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                )
            }
        } else {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = image.alt ?: "",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(
                        width = with(density) { baseW.toDp() },
                        height = with(density) { baseH.toDp() },
                    )
                    .graphicsLayer {
                        scaleX = zoom.scale
                        scaleY = zoom.scale
                        translationX = zoom.offsetX
                        translationY = zoom.offsetY
                    },
            )
        }

        // Жесты: свой цикл на awaitEachGesture — нужен момент отпускания пальцев
        // (для double-tap) и переключение страниц только при масштабе 1.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(key, viewportW, viewportH, baseW, baseH, images.size) {
                    var lastTapTime = 0L
                    var lastTapPos = Offset.Zero
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downTime = down.uptimeMillis
                        var moved = 0f
                        var swipe = 0f
                        var maxPointers = 1
                        var endPos = down.position
                        var endTime = downTime
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                val up = event.changes.firstOrNull()
                                if (up != null) {
                                    endPos = up.position
                                    endTime = up.uptimeMillis
                                }
                                break
                            }
                            maxPointers = maxOf(maxPointers, pressed.size)
                            if (pressed.size > 1) {
                                val zoomChange = event.calculateZoom()
                                val pan = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = false)
                                if (zoomChange != 1f || pan != Offset.Zero) {
                                    zoom = ImageZoom.transform(
                                        state = zoom,
                                        zoomChange = zoomChange,
                                        panX = pan.x,
                                        panY = pan.y,
                                        centroidX = centroid.x - viewportW / 2f,
                                        centroidY = centroid.y - viewportH / 2f,
                                        contentW = baseW,
                                        contentH = baseH,
                                        viewportW = viewportW,
                                        viewportH = viewportH,
                                    )
                                }
                                swipe = 0f
                                moved += pan.getDistance()
                            } else {
                                val change = pressed.first()
                                val delta = change.positionChange()
                                moved += delta.getDistance()
                                if (ImageZoom.isZoomed(zoom)) {
                                    zoom = ImageZoom.pan(
                                        state = zoom,
                                        dx = delta.x,
                                        dy = delta.y,
                                        contentW = baseW,
                                        contentH = baseH,
                                        viewportW = viewportW,
                                        viewportH = viewportH,
                                    )
                                } else if (images.size > 1) {
                                    swipe += delta.x
                                    val dir = ImageZoom.pageDirection(swipe, pageThresholdPx)
                                    if (dir != 0) {
                                        val next = index + dir
                                        if (next in images.indices) index = next
                                        swipe = 0f
                                    }
                                }
                            }
                        }

                        val isTap = maxPointers == 1 && moved < viewConfiguration.touchSlop &&
                            endTime - downTime < 300L
                        if (isTap) {
                            val isDouble = endTime - lastTapTime < 350L &&
                                (endPos - lastTapPos).getDistance() < doubleTapSlopPx
                            if (isDouble) {
                                zoom = ImageZoom.doubleTap(
                                    state = zoom,
                                    tapX = endPos.x - viewportW / 2f,
                                    tapY = endPos.y - viewportH / 2f,
                                    contentW = baseW,
                                    contentH = baseH,
                                    viewportW = viewportW,
                                    viewportH = viewportH,
                                )
                                lastTapTime = 0L
                            } else {
                                lastTapTime = endTime
                                lastTapPos = endPos
                            }
                        }
                    }
                },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (images.size > 1) "${index + 1} / ${images.size}" else "",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 12.dp),
            )
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Закрыть",
                    tint = Color.White,
                )
            }
        }

        Text(
            text = if (ImageZoom.isZoomed(zoom)) {
                "Перетаскивайте пальцем · двойной тап — сброс"
            } else if (images.size > 1) {
                "Двойной тап — увеличить · свайп — другая страница"
            } else {
                "Двойной тап — увеличить"
            },
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp, start = 24.dp, end = 24.dp),
        )
    }
}
