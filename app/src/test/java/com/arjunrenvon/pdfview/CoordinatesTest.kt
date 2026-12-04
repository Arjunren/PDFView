package com.arjunrenvon.pdfview

import org.junit.Assert.assertEquals
import org.junit.Test

class CoordinatesTest {
    @Test fun rotatedCropCornersAndScaling() {
        val cases = listOf(
            Triple(0, Point(17f, 353f), Point(257f, 53f)),
            Triple(90, Point(17f, 53f), Point(257f, 353f)),
            Triple(180, Point(257f, 53f), Point(17f, 353f)),
            Triple(270, Point(257f, 353f), Point(17f, 53f)),
        )
        cases.forEach { (rotation, topLeft, bottomRight) ->
            val transform = pageTransform(rotation, 17f, 53f, 240f, 300f, PageSize(60f, 75f))
            assertEquals(topLeft, transform.point(Point(0f, 0f)))
            assertEquals(bottomRight, transform.point(Point(60f, 75f)))
            assertEquals(Point(137f, 203f), transform.point(Point(30f, 37.5f)))
        }
    }

    @Test fun exifRotationsAndMirrorsMapAsExpected() {
        val topLeft = listOf(Point(0f, 0f), Point(1f, 0f), Point(1f, 1f), Point(0f, 1f),
            Point(0f, 0f), Point(1f, 0f), Point(1f, 1f), Point(0f, 1f))
        val topRight = listOf(Point(1f, 0f), Point(0f, 0f), Point(0f, 1f), Point(1f, 1f),
            Point(0f, 1f), Point(1f, 1f), Point(1f, 0f), Point(0f, 0f))
        (1..8).forEach {
            assertEquals(topLeft[it - 1], orient(0f, 0f, it))
            assertEquals(topRight[it - 1], orient(1f, 0f, it))
        }
    }
}
