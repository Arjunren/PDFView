package com.arjunrenvon.pdfview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.util.LruCache
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal const val INK_COLOR = 0xFF102444.toInt()
private const val TEXT_SCALE = 4f
private const val TEXT_PADDING = 2f

internal object AnnotationDrawing {
    private data class LayoutKey(val style: TextStyle, val width: Float)
    private val layouts = LruCache<LayoutKey, StaticLayout>(24)

    private fun paint(style: TextStyle) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = style.color
        textSize = style.size * TEXT_SCALE
        val face = when {
            style.bold && style.italic -> Typeface.BOLD_ITALIC
            style.bold -> Typeface.BOLD
            style.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        typeface = Typeface.create("sans-serif", face)
    }

    private fun layout(style: TextStyle, width: Float): StaticLayout {
        val available = ((width - TEXT_PADDING * 2) * TEXT_SCALE).toInt().coerceAtLeast(1)
        return StaticLayout.Builder.obtain(style.text, 0, style.text.length, paint(style), available)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(true)
            .build()
    }

    fun textSize(style: TextStyle, page: PageSize): PageSize {
        val desired = Layout.getDesiredWidth(style.text, paint(style)) / TEXT_SCALE
        val width = (ceil(desired) + TEXT_PADDING * 2 + 1).coerceIn(8f, max(8f, page.width))
        return PageSize(width, layout(style, width).height / TEXT_SCALE + TEXT_PADDING * 2)
    }

    fun text(canvas: Canvas, mark: Mark, preview: Boolean = true) {
        val style = (mark.content as MarkContent.Text).style
        val key = LayoutKey(style, mark.width)
        val layout = if (preview) layouts[key] ?: layout(style, mark.width).also { layouts.put(key, it) }
        else layout(style, mark.width)
        canvas.save()
        canvas.translate(TEXT_PADDING, TEXT_PADDING)
        canvas.scale(1 / TEXT_SCALE, 1 / TEXT_SCALE)
        layout.draw(canvas)
        canvas.restore()
    }

    fun textBitmap(mark: Mark): Bitmap {
        val scale = min(TEXT_SCALE, sqrt(6_000_000f / (mark.width * mark.height)))
        return Bitmap.createBitmap(
            ceil(mark.width * scale).toInt().coerceAtLeast(1),
            ceil(mark.height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        ).also { bitmap ->
            bitmap.eraseColor(Color.TRANSPARENT)
            val canvas = Canvas(bitmap)
            canvas.scale(bitmap.width / mark.width, bitmap.height / mark.height)
            text(canvas, mark, preview = false)
        }
    }

    fun inkWidth(width: Float, height: Float): Float = min(width, height) * .055f

    fun ink(canvas: Canvas, signature: Signature, width: Float, height: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK_COLOR
            strokeWidth = inkWidth(width, height)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            style = Paint.Style.STROKE
        }
        signature.strokes.forEach { stroke ->
            if (stroke.size == 1) {
                val point = stroke.first()
                paint.style = Paint.Style.FILL
                canvas.drawCircle(point.x * width, point.y * height, paint.strokeWidth / 2, paint)
                paint.style = Paint.Style.STROKE
            } else if (stroke.isNotEmpty()) {
                val path = Path().apply {
                    moveTo(stroke.first().x * width, stroke.first().y * height)
                    stroke.drop(1).forEach { lineTo(it.x * width, it.y * height) }
                }
                canvas.drawPath(path, paint)
            }
        }
    }
}

internal fun normalizeSignature(strokes: List<List<Point>>): Signature? {
    val points = strokes.flatten()
    if (points.isEmpty()) return null
    val left = points.minOf { it.x }
    val top = points.minOf { it.y }
    val width = points.maxOf { it.x } - left
    val height = points.maxOf { it.y } - top
    val minimum = max(12f, hypot(width, height) * .12f)
    val padding = minimum * .45f
    val paddedWidth = max(width, minimum) + padding * 2
    val paddedHeight = max(height, minimum) + padding * 2
    val offsetX = (paddedWidth - width) / 2 - left
    val offsetY = (paddedHeight - height) / 2 - top
    return Signature(strokes.map { stroke -> stroke.map { Point(
        (it.x + offsetX) / paddedWidth, (it.y + offsetY) / paddedHeight,
    ) } }, paddedWidth / paddedHeight)
}
