package com.arjunrenvon.pdfview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfWorkflowTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun annotationsSurviveExportAndRenderOnRotatedCroppedPage() {
        PDFBoxResourceLoader.init(context)
        val files = PdfFiles(context)
        val source = files.uniqueShareFile("source.pdf")
        PDDocument().use { pdf ->
            val first = PDPage(PDRectangle(320f, 400f))
            pdf.addPage(first)
            PDPageContentStream(pdf, first).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 14f)
                stream.newLineAtOffset(20f, 370f)
                stream.showText("Original selectable content")
                stream.endText()
            }
            (0..3).forEach { turn ->
                pdf.addPage(PDPage(PDRectangle(320f, 400f)).apply {
                    cropBox = PDRectangle(17f, 21f, 240f, 300f)
                    rotation = turn * 90
                })
            }
            pdf.save(source)
        }
        val original = source.readBytes()
        val png = files.uniqueShareFile("image.png")
        val image = Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888)
        Canvas(image).apply {
            val paint = Paint().apply { color = Color.GREEN }
            drawRect(0f, 0f, 60f, 20f, paint)
            paint.color = Color.YELLOW
            drawRect(0f, 20f, 60f, 40f, paint)
        }
        png.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        val photo = files.addImage(uri(png))
        val exported = files.uniqueShareFile("edited.pdf")
        val note = PageNote(2, "Confirm the total")
        val sourceUri = uri(source)
        files.open(sourceUri).use { document ->
            assertEquals(5, document.count)
            val marks = (1..4).flatMap { page ->
                val size = checkNotNull(document.size(page))
                val style = TextStyle("Signed ✓", 18f, Color.RED, bold = true, italic = true)
                val text = AnnotationDrawing.textSize(style, size)
                listOf(
                    Mark(page, size, Point(100f, 65f), text.width, text.height, MarkContent.Text(style)),
                    Mark(page, size, Point(100f, 115f), 60f, 30f, MarkContent.Ink(
                        Signature(listOf(listOf(Point(.1f, .75f), Point(.5f, .25f), Point(.9f, .75f))), 2f)
                    )),
                    Mark(page, size, Point(100f, 175f), 60f, 40f, photo, rotation = 90f),
                )
            }
            val edits = Edits(marks, "Agreed PDF", listOf(note))
            files.persist(sourceUri, edits)
            assertEquals(edits, files.restore(document))
            files.export(document, edits, exported)
        }
        assertArrayEquals(original, source.readBytes())
        val saved = files.uniqueShareFile("saved.pdf")
        files.writeDestination(exported, uri(saved), replace = false)
        files.writeDestination(exported, uri(saved), replace = true)
        assertArrayEquals(exported.readBytes(), saved.readBytes())
        val sharedUri = uri(saved)
        context.contentResolver.openInputStream(sharedUri).use {
            val header = ByteArray(4)
            java.io.DataInputStream(checkNotNull(it)).readFully(header)
            assertEquals("%PDF", header.decodeToString())
        }
        files.open(sharedUri).use { document ->
            assertEquals(Edits(description = "Agreed PDF", notes = listOf(note)), document.embedded)
            (1..4).forEach { page ->
                val bitmap = checkNotNull(document.tile(page, 1f, 0, 0, 220, 220))
                assertTrue("Text on page $page", (55..145).any { x -> (55..75).any { y ->
                    val pixel = bitmap.getPixel(x, y)
                    Color.red(pixel) > 165 && Color.green(pixel) < 100
                } })
                assertTrue("Signature on page $page", (96..104).any { x -> (105..111).any { y ->
                    Color.red(bitmap.getPixel(x, y)) < 90
                } })
                assertEquals("Image right on page $page", Color.GREEN, bitmap.getPixel(111, 175))
                assertEquals("Image left on page $page", Color.YELLOW, bitmap.getPixel(89, 175))
                bitmap.recycle()
            }
        }
        PDDocument.load(exported).use { pdf ->
            assertTrue(PDFTextStripper().getText(pdf).contains("Original selectable content"))
            assertEquals("Confirm the total", pdf.getPage(2).annotations.single().contents)
        }
    }

    private fun uri(file: java.io.File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}
