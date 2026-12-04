package com.arjunrenvon.pdfview

internal fun orient(x: Float, y: Float, orientation: Int): Point = when (orientation) {
    2 -> Point(1 - x, y)
    3 -> Point(1 - x, 1 - y)
    4 -> Point(x, 1 - y)
    5 -> Point(y, x)
    6 -> Point(1 - y, x)
    7 -> Point(1 - y, 1 - x)
    8 -> Point(y, 1 - x)
    else -> Point(x, y)
}

internal data class PageTransform(val a: Float, val b: Float, val c: Float, val d: Float, val x: Float, val y: Float) {
    fun point(point: Point) = Point(a * point.x + c * point.y + x, b * point.x + d * point.y + y)
}

internal fun pageTransform(rotation: Int, left: Float, bottom: Float, width: Float, height: Float, display: PageSize): PageTransform {
    val horizontal = width / display.width
    val vertical = height / display.height
    val rotatedHorizontal = height / display.width
    val rotatedVertical = width / display.height
    return when (rotation) {
        90 -> PageTransform(0f, rotatedHorizontal, rotatedVertical, 0f, left, bottom)
        180 -> PageTransform(-horizontal, 0f, 0f, vertical, left + width, bottom)
        270 -> PageTransform(0f, -rotatedHorizontal, -rotatedVertical, 0f, left + width, bottom + height)
        else -> PageTransform(horizontal, 0f, 0f, -vertical, left, bottom + height)
    }
}
