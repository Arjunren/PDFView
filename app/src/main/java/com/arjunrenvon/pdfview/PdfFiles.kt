package com.arjunrenvon.pdfview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.util.Matrix
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal class OpenPdf(
    val uri: Uri,
    val title: String,
    val file: File,
    private val renderer: PdfRenderer,
) : AutoCloseable {
    val count = renderer.pageCount
    private var closed = false
    private val sizes = arrayOfNulls<PageSize>(count)
    var embedded = Edits()
        private set

    fun loadEmbedded(pdf: PDDocument) {
        val info = pdf.documentInformation
        val metadata = info.getCustomMetadataValue("PDFViewEdits")
        val description = info.subject.orEmpty()
        embedded = if (metadata == null) Edits(description = description) else try {
            Edits.fromJson(JSONObject(metadata)).copy(marks = emptyList())
        } catch (_: org.json.JSONException) {
            Edits(description = description)
        }
    }

    @Synchronized
    fun size(index: Int): PageSize? {
        if (closed) return null
        return sizes[index] ?: renderer.openPage(index).use {
            PageSize(it.width.toFloat().coerceAtLeast(1f), it.height.toFloat().coerceAtLeast(1f))
                .also { size -> sizes[index] = size }
        }
    }

    @Synchronized
    fun tile(index: Int, zoom: Float, x: Int, y: Int, width: Int, height: Int): Bitmap? {
        if (closed) return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(Color.WHITE)
            val matrix = android.graphics.Matrix().apply {
                setScale(zoom, zoom)
                postTranslate(-x.toFloat(), -y.toFloat())
            }
            renderer.openPage(index).use {
                it.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
            bitmap
        } catch (failure: Exception) {
            bitmap.recycle()
            throw failure
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        renderer.close()
        file.delete()
    }
}

internal data class Recent(val uri: String, val title: String, val seen: Long)

internal class PdfFiles(private val context: Context) {
    private val resolver = context.contentResolver
    private val state = context.getSharedPreferences("pdfview", Context.MODE_PRIVATE)
    private val drafts = File(context.filesDir, "drafts").apply { mkdirs() }
    private val assets = File(context.filesDir, "images").apply { mkdirs() }
    private val working = File(context.cacheDir, "working").apply { mkdirs() }
    private val shared = File(context.cacheDir, "share").apply { mkdirs() }

    fun recent(): List<Recent> {
        val items = org.json.JSONArray(state.getString("recent", "[]"))
        return List(items.length()) {
            val item = items.getJSONObject(it)
            Recent(item.getString("uri"), item.getString("title"), item.getLong("seen"))
        }
    }

    fun remember(uri: Uri, title: String) {
        val old = recent().filterNot { it.uri == uri.toString() }
        val entries = (listOf(Recent(uri.toString(), title, System.currentTimeMillis())) + old).take(24)
        val json = org.json.JSONArray().apply { entries.forEach {
            put(JSONObject().put("uri", it.uri).put("title", it.title).put("seen", it.seen))
        } }
        state.edit().putString("recent", json.toString()).apply()
    }

    fun clearRecent() { state.edit().remove("recent").apply() }
    fun dark(): Boolean = state.getBoolean("dark", false)
    fun setDark(dark: Boolean) { state.edit().putBoolean("dark", dark).apply() }
    fun lastUri(): Uri? = state.getString("active", null)?.let(Uri::parse)
    fun setLastUri(uri: Uri?) { state.edit().putString("active", uri?.toString()).apply() }
    fun signatures(): List<SavedSignature> {
        val list = org.json.JSONArray(state.getString("signatures", "[]"))
        return List(list.length()) { index ->
            val item = list.getJSONObject(index)
            SavedSignature(item.getString("id"), item.getLong("created"), Signature.fromJson(item.getJSONObject("value")))
        }
    }

    fun saveSignatures(signatures: List<SavedSignature>) {
        val list = org.json.JSONArray().apply {
            signatures.forEach { item ->
                put(JSONObject().put("id", item.id).put("created", item.created).put("value", item.signature.toJson()))
            }
        }
        state.edit().putString("signatures", list.toString()).apply()
    }

    private fun copyFrom(uri: Uri, destination: File) {
        val input = resolver.openInputStream(uri) ?: throw FileNotFoundException("Selected file is unavailable.")
        input.use { stream -> destination.outputStream().use { stream.copyTo(it) } }
    }

    private fun documentTitle(uri: Uri): String = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
        null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }?.takeIf { it.isNotBlank() } ?: "Document.pdf"

    private fun memory() = MemoryUsageSetting.setupMixed(12L * 1024 * 1024).setTempDir(working)

    fun open(uri: Uri): OpenPdf {
        val file = File.createTempFile("source-", ".pdf", working)
        var document: OpenPdf? = null
        try {
            copyFrom(uri, file)
            val title = documentTitle(uri)
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(descriptor)
            } catch (failure: Exception) {
                descriptor.close()
                throw failure
            }
            document = OpenPdf(uri, title, file, renderer)
            check(document.count > 0) { "This PDF has no pages." }
            document.size(0)
            // The native renderer can read some malformed PDFs that other readers reject.
            // Such PDFs can still be viewed and shared; export will surface any writer error.
            try {
                PDDocument.load(file, memory()).use(document::loadEmbedded)
            } catch (_: java.io.IOException) {
                // Keep the already-open native viewer available.
            }
            return document
        } catch (failure: Exception) {
            document?.close() ?: file.delete()
            throw failure
        } catch (failure: OutOfMemoryError) {
            document?.close() ?: file.delete()
            throw failure
        }
    }

    private fun draft(uri: Uri): AtomicFile {
        val digest = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray())
        return AtomicFile(File(drafts, digest.joinToString("") { "%02x".format(it) } + ".json"))
    }

    fun restore(document: OpenPdf): Edits {
        val draft = draft(document.uri)
        val bytes = try { draft.readFully() } catch (_: FileNotFoundException) { return document.embedded }
        val edits = Edits.fromJson(JSONObject(bytes.decodeToString()))
        return edits.copy(
            marks = edits.marks.filter { it.page in 0 until document.count },
            notes = edits.notes.filter { it.page in 0 until document.count },
        )
    }

    fun persist(uri: Uri, edits: Edits) {
        val bytes = edits.toJson().toString().encodeToByteArray()
        val target = draft(uri)
        val stream = target.startWrite()
        try {
            stream.write(bytes)
            target.finishWrite(stream)
        } catch (failure: Exception) {
            target.failWrite(stream)
            throw failure
        }
    }

    fun addImage(uri: Uri): MarkContent.Photo {
        val name = UUID.randomUUID().toString()
        val file = File(assets, name)
        try {
            copyFrom(uri, file)
            val info = imageInfo(file)
            return MarkContent.Photo(name, if (info.orientation in 5..8) {
                info.height.toFloat() / info.width
            } else info.width.toFloat() / info.height)
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
    }

    private data class ImageInfo(val width: Int, val height: Int, val jpeg: Boolean, val orientation: Int)

    private fun imageInfo(file: File): ImageInfo {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "This image format could not be opened." }
        val orientation = try {
            ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1).coerceIn(1, 8)
        } catch (_: java.io.IOException) { 1 }
        return ImageInfo(bounds.outWidth, bounds.outHeight, bounds.outMimeType == "image/jpeg", orientation)
    }

    private fun decode(file: File, info: ImageInfo, pixels: Long): Bitmap {
        var sample = 1
        while ((info.width.toLong() / sample) * (info.height.toLong() / sample) > pixels) sample *= 2
        return checkNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        })) { "This image could not be decoded." }
    }

    fun preview(asset: String): ImagePreview {
        val file = File(assets, asset)
        val info = imageInfo(file)
        return ImagePreview(decode(file, info, 1_000_000), info.orientation)
    }

    fun uniqueShareFile(title: String): File {
        val cutoff = System.currentTimeMillis() - 3 * 24 * 60 * 60 * 1000L
        shared.listFiles()?.forEach { folder ->
            if (folder.lastModified() < cutoff) {
                folder.listFiles()?.forEach(File::delete)
                folder.delete()
            }
        }
        val folder = File(shared, UUID.randomUUID().toString()).apply { check(mkdir()) }
        val safe = title.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_").trim()
        val stem = safe.substringBeforeLast('.', safe).take(60).trim('.').ifBlank { "Document" }
        val extension = safe.substringAfterLast('.', "pdf").takeIf { it.matches(Regex("[a-zA-Z0-9]{1,8}")) } ?: "pdf"
        return File(folder, "$stem.$extension")
    }

    fun writeDestination(source: File, uri: Uri, replace: Boolean) {
        val backup = if (replace) File.createTempFile("backup-", ".pdf", working) else null
        fun write(file: File) {
            val output = resolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException("Save location is unavailable.")
            output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
        }
        try {
            if (backup != null) copyFrom(uri, backup)
            try {
                write(source)
            } catch (error: Exception) {
                if (backup != null) runCatching { write(backup) }.onFailure(error::addSuppressed)
                throw error
            }
        } finally {
            backup?.delete()
        }
    }

    fun copySavedPdf(uri: Uri, output: File) = copyFrom(uri, output)

    fun export(source: OpenPdf, edits: Edits, output: File) {
        if (source.embedded == edits) {
            source.file.copyTo(output, overwrite = true)
            return
        }
        PDDocument.load(source.file, memory()).use { pdf ->
            require(pdf.currentAccessPermission.canModify()) { "This PDF restricts editing." }
            edits.marks.groupBy(Mark::page).forEach { (number, marks) ->
                val page = pdf.getPage(number)
                PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
                    marks.forEach { mark ->
                        stream.saveGraphicsState()
                        stream.transform(pageCoordinates(page, mark.pageSize))
                        stream.addRect(0f, 0f, mark.pageSize.width, mark.pageSize.height)
                        stream.clip()
                        stream.transform(Matrix.getTranslateInstance(mark.center.x, mark.center.y))
                        val radians = mark.rotation / 180f * PI
                        stream.transform(Matrix(cos(radians).toFloat(), sin(radians).toFloat(),
                            -sin(radians).toFloat(), cos(radians).toFloat(), 0f, 0f))
                        stream.transform(Matrix.getTranslateInstance(-mark.width / 2, -mark.height / 2))
                        appendMark(pdf, stream, mark)
                        stream.restoreGraphicsState()
                    }
                }
            }
            if (edits.notes != source.embedded.notes) {
                val oldPages = source.embedded.notes.map(PageNote::page)
                val byPage = edits.notes.groupBy(PageNote::page)
                (oldPages + byPage.keys).distinct().filter { it in 0 until pdf.numberOfPages }.forEach { index ->
                    val page = pdf.getPage(index)
                    val box = page.cropBox
                    page.annotations = page.annotations.filterNot { it.cosObject.containsKey(NOTE_KEY) } +
                        byPage[index].orEmpty().mapIndexed { order, note ->
                            val offset = min(order * 20f, (box.height - 40f).coerceAtLeast(0f))
                            PDAnnotationText().apply {
                                contents = note.text
                                titlePopup = "PDFView"
                                annotationName = note.id
                                name = PDAnnotationText.NAME_COMMENT
                                rectangle = PDRectangle(box.lowerLeftX + 12f, box.upperRightY - 30f - offset, 18f, 18f)
                                cosObject.setString(NOTE_KEY, note.id)
                                setPage(page)
                                constructAppearances(pdf)
                            }
                        }
                }
            }
            pdf.documentInformation.subject = edits.description.ifBlank { null }
            pdf.documentInformation.setCustomMetadataValue("PDFViewEdits", edits.copy(marks = emptyList()).toJson().toString())
            pdf.save(output)
        }
    }

    private fun appendMark(pdf: PDDocument, stream: PDPageContentStream, mark: Mark) {
        when (val content = mark.content) {
            is MarkContent.Text -> {
                val bitmap = AnnotationDrawing.textBitmap(mark)
                try {
                    stream.drawImage(LosslessFactory.createFromImage(pdf, bitmap), imageMatrix(mark, 1))
                } finally { bitmap.recycle() }
            }
            is MarkContent.Photo -> {
                val asset = File(assets, content.asset)
                val info = imageInfo(asset)
                val image = if (info.jpeg && asset.length() <= 24L * 1024 * 1024) {
                    asset.inputStream().use { JPEGFactory.createFromStream(pdf, it) }
                }
                else {
                    val bitmap = decode(asset, info, 8_000_000)
                    try { LosslessFactory.createFromImage(pdf, bitmap) } finally { bitmap.recycle() }
                }
                stream.drawImage(image, imageMatrix(mark, info.orientation))
            }
            is MarkContent.Ink -> {
                val width = AnnotationDrawing.inkWidth(mark.width, mark.height)
                stream.setStrokingColor(PDColor(floatArrayOf(16 / 255f, 36 / 255f, 68 / 255f), PDDeviceRGB.INSTANCE))
                stream.setLineWidth(width)
                stream.setLineCapStyle(1)
                stream.setLineJoinStyle(1)
                content.signature.strokes.filter { it.isNotEmpty() }.forEach { stroke ->
                    val first = stroke.first()
                    stream.moveTo(first.x * mark.width, first.y * mark.height)
                    if (stroke.size == 1) stream.lineTo(first.x * mark.width + .01f, first.y * mark.height)
                    else for (index in 1 until stroke.size) {
                        val point = stroke[index]
                        stream.lineTo(point.x * mark.width, point.y * mark.height)
                    }
                    stream.stroke()
                }
            }
        }
    }

    private fun imageMatrix(mark: Mark, orientation: Int): Matrix {
        val topLeft = orient(0f, 1f, orientation)
        val x = orient(1f, 1f, orientation)
        val y = orient(0f, 0f, orientation)
        return Matrix(
            (x.x - topLeft.x) * mark.width, (x.y - topLeft.y) * mark.height,
            (y.x - topLeft.x) * mark.width, (y.y - topLeft.y) * mark.height,
            topLeft.x * mark.width, topLeft.y * mark.height,
        )
    }

    private fun pageCoordinates(page: PDPage, size: PageSize): Matrix {
        val box = page.cropBox
        val transform = pageTransform(page.rotation, box.lowerLeftX, box.lowerLeftY, box.width, box.height, size)
        return Matrix(transform.a, transform.b, transform.c, transform.d, transform.x, transform.y)
    }

    companion object { private val NOTE_KEY = COSName.getPDFName("PDFViewNote") }
}

internal data class ImagePreview(val bitmap: Bitmap, val orientation: Int)
