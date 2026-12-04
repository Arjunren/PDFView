package com.arjunrenvon.pdfview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** A page strip rendered as visible 512px tiles. All mark geometry stays in page points. */
internal class PdfSurface(
    context: Context,
    private val pdf: OpenPdf,
    private val files: PdfFiles,
    private val initial: Viewport,
    private val onViewport: (Viewport) -> Unit,
    private val onTap: (Int, PageSize, Point, Mark?) -> Unit,
    private val onEditText: (Mark) -> Unit,
    private val onCommit: (Mark) -> Unit,
    private val onError: (String) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val inset = 12f * density
    private val gap = 12f * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(43, 105, 221) }
    private val clip = RectF()
    private val sizes = arrayOfNulls<PageSize>(pdf.count)
    private val firstSize = PageSize(612f, 792f)
    private val starts = FloatArray(pdf.count + 1)
    private val scales = FloatArray(pdf.count)
    private val scroller = OverScroller(context)
    private val worker = Executors.newSingleThreadExecutor()
    private var rendering = false
    private var active = true
    private val failedPages = mutableSetOf<Int>()
    private val failedPhotos = mutableSetOf<String>()
    private var tileRequest: Tile? = null
    private var photoRequest: String? = null
    private var pageRequest: Int? = null
    private var fit = initial.fit
    private var zoom = initial.zoom
    private var scrollYPosition = 0f
    private var panX = 0f
    private var marks = emptyMap<Int, List<Mark>>()
    private var selected: String? = null
    private var placing = false
    private var background = Color.rgb(224, 231, 241)
    private var pendingAnchor: Viewport? = initial
    private var lastViewport = initial
    private var drag: Drag? = null
    private var moved: Mark? = null
    private var multiTouch = false

    private data class Tile(val page: Int, val tier: Int, val column: Int, val row: Int)
    private data class Anchor(val page: Int, val point: Point)
    private data class Drag(val mark: Mark, val start: Point, val resize: Boolean)

    private val tiles = object : LruCache<Tile, Bitmap>(36 * 1024 * 1024) {
        override fun sizeOf(key: Tile, value: Bitmap): Int = value.allocationByteCount
    }
    private val photos = object : LruCache<String, ImagePreview>(10 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImagePreview): Int = value.bitmap.allocationByteCount
    }

    init {
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "PDF document. Scroll to read and pinch to zoom."
    }

    fun update(edits: Edits, selected: String?, placing: Boolean, dark: Boolean) {
        marks = edits.marks.groupBy(Mark::page)
        this.selected = selected
        this.placing = placing
        background = if (dark) Color.rgb(18, 27, 42) else Color.rgb(224, 231, 241)
        invalidate()
    }

    fun goTo(page: Int) {
        scroller.forceFinished(true)
        val index = page.coerceIn(0, pdf.count - 1)
        scrollYPosition = starts[index] - gap
        panX = 0f
        // Permit the last page to align at the top, including when fitting an entire page.
        clamp()
        publish(index)
        invalidate()
    }

    fun fitTo(mode: Fit) {
        if (width <= 0 || height <= 0) return
        val page = lastViewport.page
        fit = mode
        zoom = 1f
        recompute()
        goTo(page)
    }

    fun zoomBy(factor: Float) {
        if (width > 0 && height > 0) changeZoom(factor, width / 2f, height / 2f, width / 2f, height / 2f)
    }

    private fun pageSize(page: Int) = sizes[page] ?: sizes[0] ?: firstSize
    private fun widthScale(page: Int) = ((width - inset * 2) / pageSize(page).width).coerceAtLeast(.01f)
    private fun pageHeight(page: Int) = pageSize(page).height * scales[page]
    private fun left(page: Int) = (width - pageSize(page).width * scales[page]) / 2f - panX

    private fun recompute() {
        if (width == 0 || height == 0) return
        var top = gap
        for (index in sizes.indices) {
            starts[index] = top
            val scale = widthScale(index)
            scales[index] = when (fit) {
                Fit.WIDTH -> scale
                Fit.PAGE -> min(scale, ((height - gap * 2) / pageSize(index).height).coerceAtLeast(.01f))
                Fit.CUSTOM -> scale * zoom
            }
            top += pageHeight(index) + gap
        }
        starts[pdf.count] = top
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val anchor = pendingAnchor ?: lastViewport
        recompute()
        restore(anchor)
        pendingAnchor = null
        publish()
    }

    private fun restore(viewport: Viewport) {
        scrollYPosition = starts[viewport.page] + pageHeight(viewport.page) * viewport.fraction
        panX = (viewport.centerX - .5f) * pageSize(viewport.page).width * scales[viewport.page]
        clamp()
    }

    private fun pageAt(y: Float): Int {
        var low = 0
        var high = pdf.count - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (starts[middle] - gap / 2 <= y) low = middle else high = middle - 1
        }
        return low
    }

    private fun currentPage(): Int {
        val first = pageAt(scrollYPosition)
        var best = first
        var largest = 0f
        var page = first
        while (page < pdf.count && starts[page] < scrollYPosition + height) {
            val visible = min(starts[page] + pageHeight(page), scrollYPosition + height) -
                max(starts[page], scrollYPosition)
            if (visible > largest) {
                largest = visible
                best = page
            }
            page++
        }
        return best
    }

    private fun maxScroll() = max(0f, max(starts[pdf.count] - height, starts[pdf.count - 1] - gap))

    private fun maxPan(page: Int) = max(0f, (pageSize(page).width * scales[page] - width) / 2 + inset)

    private fun clamp() {
        scrollYPosition = scrollYPosition.coerceIn(0f, maxScroll())
        val boundary = maxPan(currentPage())
        panX = panX.coerceIn(-boundary, boundary)
    }

    private fun publish(page: Int = currentPage()) {
        val fraction = (scrollYPosition - starts[page]) / pageHeight(page).coerceAtLeast(1f)
        lastViewport = Viewport(page, fraction, .5f + panX / (pageSize(page).width * scales[page]).coerceAtLeast(1f), zoom, fit)
        onViewport(lastViewport)
    }

    private fun pointAt(x: Float, y: Float): Anchor {
        val page = pageAt(y + scrollYPosition)
        return Anchor(page, Point((x - left(page)) / scales[page],
            (y + scrollYPosition - starts[page]) / scales[page]))
    }

    private fun changeZoom(factor: Float, oldX: Float, oldY: Float, x: Float, y: Float) {
        val anchor = pointAt(oldX, oldY)
        val before = scales[anchor.page] / widthScale(anchor.page)
        fit = Fit.CUSTOM
        zoom = (before * factor).coerceIn(.2f, 6f)
        recompute()
        val scale = scales[anchor.page]
        scrollYPosition = starts[anchor.page] + anchor.point.y * scale - y
        panX = (width - pageSize(anchor.page).width * scale) / 2 + anchor.point.x * scale - x
        clamp()
        publish()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!active || width <= 0 || height <= 0) return
        // Compose supplies a canvas shared with the surrounding toolbar.
        canvas.save()
        canvas.clipRect(0, 0, width, height)
        paint.color = background
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        tileRequest = null
        photoRequest = null
        pageRequest = null
        val visibleBottom = scrollYPosition + height
        var page = pageAt(scrollYPosition)
        while (page < pdf.count && starts[page] < visibleBottom) {
            drawPage(canvas, page)
            page++
        }
        canvas.restore()
        schedule()
    }

    private fun drawPage(canvas: Canvas, page: Int) {
        val geometry = pageSize(page)
        val scale = scales[page]
        val left = left(page)
        val top = starts[page] - scrollYPosition
        val right = left + geometry.width * scale
        val bottom = top + geometry.height * scale
        paint.color = Color.argb(21, 16, 36, 68)
        canvas.drawRect(left + density, top + 2 * density, right + density, bottom + 3 * density, paint)
        paint.color = Color.WHITE
        canvas.drawRect(left, top, right, bottom, paint)
        if (sizes[page] == null) {
            if (pageRequest == null && page !in failedPages) pageRequest = page
            return
        }
        canvas.save()
        canvas.clipRect(left, top, right, bottom)
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        val tier = (ln(scale) / ln(TIER_FACTOR)).roundToInt()
        val thumbnail = Tile(page, THUMBNAIL, 0, 0)
        val low = tiles[thumbnail]
        if (low == null) {
            if (tileRequest == null && page !in failedPages) tileRequest = thumbnail
        } else {
            clip.set(0f, 0f, geometry.width, geometry.height)
            canvas.drawBitmap(low, null, clip, paint)
        }
        val renderedScale = renderScale(tier, geometry)
        val firstColumn = (max(0f, -left) / scale * renderedScale / TILE_SIZE).toInt()
        val firstRow = (max(0f, -top) / scale * renderedScale / TILE_SIZE).toInt()
        val lastColumn = ceil(min(geometry.width, (width - left) / scale) * renderedScale / TILE_SIZE).toInt()
        val lastRow = ceil(min(geometry.height, (height - top) / scale) * renderedScale / TILE_SIZE).toInt()
        for (row in firstRow until lastRow) {
            for (column in firstColumn until lastColumn) {
                val key = Tile(page, tier, column, row)
                val bitmap = tiles[key]
                if (bitmap == null) {
                    if (tileRequest == null && page !in failedPages) tileRequest = key
                } else {
                    val x = column * TILE_SIZE / renderedScale
                    val y = row * TILE_SIZE / renderedScale
                    clip.set(x, y, x + bitmap.width / renderedScale, y + bitmap.height / renderedScale)
                    canvas.drawBitmap(bitmap, null, clip, paint)
                }
            }
        }
        marks[page].orEmpty().forEach { original ->
            val mark = moved?.takeIf { it.id == original.id } ?: original
            drawMark(canvas, mark, scale)
        }
        canvas.restore()
    }

    private fun drawMark(canvas: Canvas, mark: Mark, scale: Float) {
        canvas.save()
        canvas.translate(mark.center.x, mark.center.y)
        canvas.rotate(mark.rotation)
        canvas.translate(-mark.width / 2, -mark.height / 2)
        when (val content = mark.content) {
            is MarkContent.Text -> AnnotationDrawing.text(canvas, mark)
            is MarkContent.Ink -> AnnotationDrawing.ink(canvas, content.signature, mark.width, mark.height)
            is MarkContent.Photo -> {
                val preview = photos[content.asset]
                if (preview == null) {
                    if (photoRequest == null && content.asset !in failedPhotos) photoRequest = content.asset
                } else drawPhoto(canvas, mark, preview)
            }
        }
        if (selected == mark.id) {
            outline.style = Paint.Style.STROKE
            outline.strokeWidth = 1.5f * density / scale
            canvas.drawRect(0f, 0f, mark.width, mark.height, outline)
            outline.style = Paint.Style.FILL
            canvas.drawCircle(mark.width, mark.height, 5f * density / scale, outline)
        }
        canvas.restore()
    }

    private fun drawPhoto(canvas: Canvas, mark: Mark, preview: ImagePreview) {
        val bitmap = preview.bitmap
        val origin = orient(0f, 0f, preview.orientation)
        val x = orient(1f, 0f, preview.orientation)
        val y = orient(0f, 1f, preview.orientation)
        val matrix = Matrix().apply {
            setValues(floatArrayOf(
                (x.x - origin.x) * mark.width / bitmap.width, (y.x - origin.x) * mark.width / bitmap.height, origin.x * mark.width,
                (x.y - origin.y) * mark.height / bitmap.width, (y.y - origin.y) * mark.height / bitmap.height, origin.y * mark.height,
                0f, 0f, 1f,
            ))
        }
        canvas.drawBitmap(bitmap, matrix, paint)
    }

    private fun renderScale(tier: Int, size: PageSize): Float =
        if (tier == THUMBNAIL) 350f / max(size.width, size.height) else TIER_FACTOR.pow(tier)

    private fun schedule() {
        if (rendering || !active) return
        val page = pageRequest
        val photo = photoRequest
        val tile = tileRequest
        if (page == null && photo == null && tile == null) return
        rendering = true
        fun reportFailure() {
            post {
                if (active) {
                    if (photo != null && page == null) {
                        if (failedPhotos.add(photo)) onError("An inserted image could not be displayed.")
                    } else {
                        val failed = page ?: tile?.page
                        if (failed != null && failedPages.add(failed)) onError("Page ${failed + 1} could not be rendered.")
                    }
                }
            }
        }
        worker.execute {
            try {
                when {
                    page != null -> {
                        val size = pdf.size(page)
                        post {
                            if (active && size != null && sizes[page] != size) {
                                val anchor = lastViewport
                                sizes[page] = size
                                recompute()
                                restore(anchor)
                                publish()
                            }
                        }
                    }
                    photo != null -> {
                        val image = files.preview(photo)
                        post { if (active) photos.put(photo, image) }
                    }
                    tile != null -> {
                        val size = pdf.size(tile.page)
                        if (size != null) {
                            val scale = renderScale(tile.tier, size)
                            val x = tile.column * TILE_SIZE
                            val y = tile.row * TILE_SIZE
                            val w = min(TILE_SIZE, ceil(size.width * scale).toInt() - x)
                            val h = min(TILE_SIZE, ceil(size.height * scale).toInt() - y)
                            if (w > 0 && h > 0) {
                                val bitmap = pdf.tile(tile.page, scale, x, y, w, h)
                                if (bitmap != null) post { if (active) tiles.put(tile, bitmap) }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                reportFailure()
            } catch (_: OutOfMemoryError) {
                reportFailure()
            } finally {
                post { rendering = false; if (active) invalidate() }
            }
        }
    }

    private fun local(point: Point, mark: Mark): Point {
        val x = point.x - mark.center.x
        val y = point.y - mark.center.y
        val radians = Math.toRadians(mark.rotation.toDouble())
        return Point((x * cos(radians) + y * sin(radians)).toFloat(),
            (-x * sin(radians) + y * cos(radians)).toFloat())
    }

    private fun hit(anchor: Anchor, onlySelected: Boolean = false): Mark? {
        val slop = 9f * density / scales[anchor.page]
        return marks[anchor.page].orEmpty().lastOrNull { mark ->
            val point = local(anchor.point, mark)
            (!onlySelected || mark.id == selected) &&
                abs(point.x) <= mark.width / 2 + slop && abs(point.y) <= mark.height / 2 + slop
        }
    }

    private fun position(drag: Drag, point: Point): Mark {
        val mark = drag.mark
        val deltaX = point.x - drag.start.x
        val deltaY = point.y - drag.start.y
        if (!drag.resize) return mark.copy(center = Point(
            (mark.center.x + deltaX).coerceIn(0f, mark.pageSize.width),
            (mark.center.y + deltaY).coerceIn(0f, mark.pageSize.height),
        ))
        val previous = local(drag.start, mark)
        val next = local(point, mark)
        val delta = (next.x - previous.x + next.y - previous.y) / hypot(mark.width, mark.height).coerceAtLeast(1f)
        val factor = (1f + delta).coerceIn(.1f, 8f)
        val content = mark.content
        if (content is MarkContent.Text) {
            val style = content.style.copy(size = (content.style.size * factor).coerceIn(6f, 144f))
            val size = AnnotationDrawing.textSize(style, mark.pageSize)
            return mark.copy(width = size.width, height = size.height, content = MarkContent.Text(style))
        }
        val limited = min(factor, min(mark.pageSize.width / mark.width, mark.pageSize.height / mark.height) * 1.5f)
        return mark.copy(width = mark.width * limited, height = mark.height * limited)
    }

    private var previousFocus = Point(0f, 0f)
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            previousFocus = Point(detector.focusX, detector.focusY)
            return true
        }
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            changeZoom(detector.scaleFactor, previousFocus.x, previousFocus.y, detector.focusX, detector.focusY)
            previousFocus = Point(detector.focusX, detector.focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true
        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            val anchor = pointAt(event.x, event.y)
            val size = sizes[anchor.page] ?: return true
            if (anchor.point.x in 0f..size.width && anchor.point.y in 0f..size.height) {
                performClick()
                onTap(anchor.page, size, anchor.point, hit(anchor))
            }
            return true
        }
        override fun onDoubleTap(event: MotionEvent): Boolean {
            if (placing) return true
            val mark = hit(pointAt(event.x, event.y))
            if (mark?.content is MarkContent.Text) onEditText(mark)
            else if (fit == Fit.CUSTOM && zoom >= 1.5f) fitTo(Fit.WIDTH)
            else changeZoom(1.8f, event.x, event.y, event.x, event.y)
            return true
        }
        override fun onScroll(first: MotionEvent?, last: MotionEvent, dx: Float, dy: Float): Boolean {
            if (multiTouch) return true
            val handling = drag
            if (handling != null) {
                val page = handling.mark.page
                moved = position(handling, Point((last.x - left(page)) / scales[page],
                    (last.y + scrollYPosition - starts[page]) / scales[page]))
            } else {
                panX += dx
                scrollYPosition += dy
                clamp()
                publish()
            }
            invalidate()
            return true
        }
        override fun onFling(first: MotionEvent?, last: MotionEvent, vx: Float, vy: Float): Boolean {
            if (multiTouch || drag != null) return false
            val limit = maxPan(currentPage()).roundToInt()
            scroller.fling(panX.roundToInt(), scrollYPosition.roundToInt(), -vx.toInt(), -vy.toInt(),
                -limit, limit, 0, maxScroll().roundToInt())
            postInvalidateOnAnimation()
            return true
        }
    })

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                multiTouch = false
                if (!placing) {
                    val anchor = pointAt(event.x, event.y)
                    val mark = hit(anchor, onlySelected = true)
                    if (mark != null) {
                        val point = local(anchor.point, mark)
                        val slop = 15f * density / scales[anchor.page]
                        drag = Drag(mark, anchor.point, hypot(point.x - mark.width / 2, point.y - mark.height / 2) <= slop)
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                drag = null
                moved = null
            }
        }
        pinch.onTouchEvent(event)
        gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (event.actionMasked == MotionEvent.ACTION_UP) moved?.let(onCommit)
            drag = null
            moved = null
            invalidate()
        }
        return true
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollYPosition = scroller.currY.toFloat()
            panX = scroller.currX.toFloat()
            clamp()
            publish()
            postInvalidateOnAnimation()
        }
    }

    fun release() {
        active = false
        worker.shutdownNow()
        tiles.evictAll()
        photos.evictAll()
    }

    private companion object {
        const val TILE_SIZE = 512
        const val TIER_FACTOR = 1.26f
        const val THUMBNAIL = Int.MIN_VALUE
    }
}
