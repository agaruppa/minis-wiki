package io.github.agaruppa.miniswiki.ui.zoom

/**
 * Состояние полноэкранного просмотра картинки: масштаб и смещение (в пикселях экрана)
 * относительно центра вьюпорта. Чистые данные — вся математика ниже проверяется JVM-тестами.
 */
data class ZoomState(
    val scale: Float = ImageZoom.MIN_SCALE,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

/**
 * Математика зум-просмотра: расчёт `inSampleSize` для декодирования, ограничение масштаба,
 * клэмп перетаскивания и переключение страниц свайпом.
 *
 * Никаких android-зависимостей — модуль покрыт обычными JVM-юнитами.
 */
object ImageZoom {

    /** Превью в статье: больше по большей стороне не держим (память + скорость). */
    const val PREVIEW_MAX_SIDE = 1600

    /** Полноэкранный зум: потолок декодирования (страница PDF 935×1210 декодируется в оригинале). */
    const val ZOOM_MAX_SIDE = 4096

    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_SCALE = 2.5f

    /** Порог «увеличенного» состояния — защита от дребезга float. */
    private const val ZOOMED_EPS = 0.01f

    /**
     * Подбирает `inSampleSize` (степень двойки) так, чтобы большая сторона после деления
     * оставалась не меньше [maxSide]. Оригинал меньше [maxSide] → 1 (без уменьшения).
     */
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxSide) {
            sample *= 2
            longest /= 2
        }
        return sample
    }

    /** Нужно ли декодировать картинку заново для зума: если превью уже в полном разрешении — нет. */
    fun shouldReusePreview(sample: Int, previewWidth: Int, previewHeight: Int, sourceWidth: Int, sourceHeight: Int): Boolean =
        sample == 1 && previewWidth > 0 && previewHeight > 0 &&
            previewWidth == sourceWidth && previewHeight == sourceHeight

    /** Размер «вписанной» в вьюпорт картинки при масштабе 1 (px). */
    fun fitSize(bitmapWidth: Int, bitmapHeight: Int, viewportWidth: Float, viewportHeight: Float): Pair<Float, Float> {
        if (bitmapWidth <= 0 || bitmapHeight <= 0 || viewportWidth <= 0f || viewportHeight <= 0f) {
            return viewportWidth.coerceAtLeast(0f) to viewportHeight.coerceAtLeast(0f)
        }
        val k = minOf(viewportWidth / bitmapWidth, viewportHeight / bitmapHeight)
        return (bitmapWidth * k) to (bitmapHeight * k)
    }

    fun clampScale(scale: Float): Float =
        if (scale.isNaN()) MIN_SCALE else scale.coerceIn(MIN_SCALE, MAX_SCALE)

    /** Предельное смещение по оси: насколько можно увести картинку от центра. */
    fun maxOffset(contentSize: Float, viewportSize: Float, scale: Float): Float =
        ((contentSize * scale - viewportSize) / 2f).coerceAtLeast(0f)

    fun isZoomed(state: ZoomState): Boolean = state.scale > MIN_SCALE + ZOOMED_EPS

    fun clamp(state: ZoomState, contentW: Float, contentH: Float, viewportW: Float, viewportH: Float): ZoomState {
        val scale = clampScale(state.scale)
        val maxX = maxOffset(contentW, viewportW, scale)
        val maxY = maxOffset(contentH, viewportH, scale)
        return ZoomState(
            scale = scale,
            offsetX = state.offsetX.coerceIn(-maxX, maxX),
            offsetY = state.offsetY.coerceIn(-maxY, maxY),
        )
    }

    /**
     * Жест масштабирования/перетаскивания.
     * [zoomChange] — множитель масштаба, [panX]/[panY] — сдвиг пальцев (px),
     * [centroidX]/[centroidY] — точка жеста относительно центра вьюпорта (px).
     */
    fun transform(
        state: ZoomState,
        zoomChange: Float,
        panX: Float,
        panY: Float,
        centroidX: Float,
        centroidY: Float,
        contentW: Float,
        contentH: Float,
        viewportW: Float,
        viewportH: Float,
    ): ZoomState {
        val newScale = clampScale(state.scale * if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f)
        val k = newScale / state.scale
        // Точка под пальцами остаётся на месте: offset' = c*(1-k) + offset*k + pan
        val newX = centroidX * (1f - k) + state.offsetX * k + panX
        val newY = centroidY * (1f - k) + state.offsetY * k + panY
        return clamp(ZoomState(newScale, newX, newY), contentW, contentH, viewportW, viewportH)
    }

    /** Перетаскивание увеличенной картинки одним пальцем. */
    fun pan(
        state: ZoomState,
        dx: Float,
        dy: Float,
        contentW: Float,
        contentH: Float,
        viewportW: Float,
        viewportH: Float,
    ): ZoomState = clamp(
        state.copy(offsetX = state.offsetX + dx, offsetY = state.offsetY + dy),
        contentW, contentH, viewportW, viewportH,
    )

    /** Double-tap: из увеличенного — сброс, из обычного — зум вокруг точки тапа. */
    fun doubleTap(
        state: ZoomState,
        tapX: Float,
        tapY: Float,
        contentW: Float,
        contentH: Float,
        viewportW: Float,
        viewportH: Float,
    ): ZoomState {
        if (isZoomed(state)) return ZoomState()
        return transform(
            state = state,
            zoomChange = DOUBLE_TAP_SCALE / state.scale,
            panX = 0f,
            panY = 0f,
            centroidX = tapX,
            centroidY = tapY,
            contentW = contentW,
            contentH = contentH,
            viewportW = viewportW,
            viewportH = viewportH,
        )
    }

    /**
     * Листание страниц свайпом при масштабе 1: возвращает +1 (следующая), -1 (предыдущая) или 0.
     * Свайп влево (отрицательный dx) — вперёд.
     */
    fun pageDirection(swipePx: Float, thresholdPx: Float): Int = when {
        thresholdPx <= 0f -> 0
        swipePx <= -thresholdPx -> 1
        swipePx >= thresholdPx -> -1
        else -> 0
    }
}
