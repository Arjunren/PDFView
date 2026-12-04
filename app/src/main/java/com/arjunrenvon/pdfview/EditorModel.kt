package com.arjunrenvon.pdfview

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.min

internal enum class Fit { WIDTH, PAGE, CUSTOM }
internal data class Viewport(val page: Int = 0, val fraction: Float = 0f, val centerX: Float = .5f,
                             val zoom: Float = 1f, val fit: Fit = Fit.WIDTH)
internal sealed interface Placement {
    data object Text : Placement
    data class Item(val content: MarkContent) : Placement
}
internal data class TextRequest(val page: Int, val size: PageSize, val point: Point, val existing: Mark? = null)
internal sealed interface EditorEvent {
    data class Message(val text: String) : EditorEvent
    data class Share(val uri: Uri, val title: String, val description: String) : EditorEvent
}
internal data class EditorState(
    val pdf: OpenPdf? = null,
    val edits: Edits = Edits(),
    val recent: List<Recent> = emptyList(),
    val signatures: List<SavedSignature> = emptyList(),
    val selected: String? = null,
    val placement: Placement? = null,
    val textRequest: TextRequest? = null,
    val page: Int = 0,
    val dark: Boolean = false,
    val working: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val saved: Boolean = false,
)

internal class EditorModel(application: Application) : AndroidViewModel(application) {
    val files = PdfFiles(application)
    private val current = MutableStateFlow(EditorState(
        recent = files.recent(), dark = files.dark(), signatures = files.signatures(),
    ))
    val state = current.asStateFlow()
    private val events = Channel<EditorEvent>(Channel.BUFFERED)
    val feedback = events.receiveAsFlow()
    private val undo = ArrayDeque<Edits>()
    private val redo = ArrayDeque<Edits>()
    private val storage = Dispatchers.IO
    private data class DraftWrite(val uri: Uri, val edits: Edits, val finished: CompletableDeferred<Unit>)
    private val writes = Channel<DraftWrite>(Channel.UNLIMITED)
    private var latestWrite: CompletableDeferred<Unit>? = null
    private var saveTarget: Uri? = null
    private var savedEdits: Edits? = null
    private var persistFailed = false
    var viewport = Viewport()
        private set

    init {
        // A single writer prevents older drafts from overwriting newer edits.
        viewModelScope.launch(storage) {
            for ((uri, edits, finished) in writes) {
                try {
                    files.persist(uri, edits)
                    withContext(Dispatchers.Main) { persistFailed = false }
                } catch (error: IOException) {
                    withContext(Dispatchers.Main) { persistFailed = true }
                    message("Draft could not be stored. Save a PDF copy before closing.")
                } finally {
                    finished.complete(Unit)
                }
            }
        }
    }

    fun resume() { if (current.value.pdf == null) files.lastUri()?.let { open(it, false) } }

    fun open(uri: Uri, persistGrant: Boolean) = operation("Opening PDF…") {
        latestWrite?.await()
        if (persistFailed && !current.value.saved) {
            message("Save a PDF copy before opening another document.")
            return@operation
        }
        val context = getApplication<Application>()
        if (persistGrant) runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val (document, edits, draftWarning) = withContext(storage) {
            val document = files.open(uri)
            try {
                Triple(document, files.restore(document), false)
            } catch (_: Exception) {
                Triple(document, document.embedded, true)
            }
        }
        val previous = current.value.pdf
        undo.clear()
        redo.clear()
        viewport = Viewport()
        saveTarget = null
        savedEdits = null
        persistFailed = false
        latestWrite = null
        files.remember(uri, document.title)
        files.setLastUri(uri)
        current.value = current.value.copy(
            pdf = document, edits = edits, recent = files.recent(), page = 0,
            selected = null, placement = null, textRequest = null, canUndo = false,
            canRedo = false, saved = false,
        )
        if (previous != null) withContext(Dispatchers.IO) { previous.close() }
        if (draftWarning) message("The previous draft could not be restored.")
    }

    fun close() {
        val snapshot = current.value
        if (snapshot.working != null) return
        if (latestWrite?.isCompleted == false) {
            operation("Saving draft…") {
                latestWrite?.await()
                leaveDocument()
            }
        } else leaveDocument()
    }

    private fun leaveDocument() {
        val snapshot = current.value
        if (persistFailed && !snapshot.saved) {
            message("Save a PDF copy before closing. The draft could not be stored.")
            return
        }
        val pdf = snapshot.pdf ?: return
        files.setLastUri(null)
        current.value = snapshot.copy(
            pdf = null, edits = Edits(), selected = null, placement = null, textRequest = null,
        )
        viewModelScope.launch(Dispatchers.IO) { pdf.close() }
    }

    fun setViewport(viewport: Viewport) {
        this.viewport = viewport
        if (current.value.page != viewport.page) current.value = current.value.copy(page = viewport.page)
    }

    fun theme(dark: Boolean) {
        files.setDark(dark)
        current.value = current.value.copy(dark = dark)
    }

    fun clearRecent() {
        files.clearRecent()
        current.value = current.value.copy(recent = emptyList())
    }

    fun forgetSignature(id: String) {
        val next = current.value.signatures.filterNot { it.id == id }
        files.saveSignatures(next)
        current.value = current.value.copy(signatures = next)
    }

    fun newSignature(signature: Signature, remember: Boolean) {
        if (remember) {
            val entry = SavedSignature(java.util.UUID.randomUUID().toString(), System.currentTimeMillis(), signature)
            val next = listOf(entry) + current.value.signatures
            files.saveSignatures(next)
            current.value = current.value.copy(signatures = next)
        }
        prepare(Placement.Item(MarkContent.Ink(signature)))
    }

    fun addImage(uri: Uri) = operation("Preparing image…") {
        val photo = withContext(Dispatchers.IO) { files.addImage(uri) }
        if (current.value.pdf != null) prepare(Placement.Item(photo), duringOperation = true)
    }

    fun prepare(placement: Placement?, duringOperation: Boolean = false) {
        if (current.value.working == null || duringOperation) {
            current.value = current.value.copy(placement = placement, selected = null, textRequest = null)
        }
    }

    fun tap(page: Int, size: PageSize, point: Point, hit: Mark?) {
        val state = current.value
        if (state.working != null) return
        when (val placement = state.placement) {
            Placement.Text -> current.value = state.copy(textRequest = TextRequest(page, size, point), placement = null)
            is Placement.Item -> {
                val ratio = when (val content = placement.content) {
                    is MarkContent.Ink -> content.signature.ratio
                    is MarkContent.Photo -> content.ratio
                    is MarkContent.Text -> return
                }
                val width = min(size.width * .36f, size.height * .35f * ratio)
                put(Mark(page, size, point, width, width / ratio, placement.content))
            }
            null -> current.value = state.copy(selected = hit?.id)
        }
    }

    fun editText(mark: Mark) {
        if (current.value.working != null) return
        current.value = current.value.copy(textRequest = TextRequest(mark.page, mark.pageSize, mark.center, mark))
    }

    fun dismissText() { current.value = current.value.copy(textRequest = null) }

    fun applyText(style: TextStyle) {
        val request = current.value.textRequest ?: return
        val size = AnnotationDrawing.textSize(style, request.size)
        val location = if (request.existing == null) Point(
            request.point.x + size.width / 2, request.point.y + size.height / 2,
        ) else request.point
        val mark = if (request.existing == null) {
            Mark(request.page, request.size, location, size.width, size.height, MarkContent.Text(style))
        } else {
            request.existing.copy(center = location, width = size.width, height = size.height, content = MarkContent.Text(style))
        }
        put(mark, constrainToPage = true)
    }

    fun put(mark: Mark, constrainToPage: Boolean = false) {
        val state = current.value
        if (state.working != null) return
        val maxX = if (constrainToPage) min(mark.width / 2, mark.pageSize.width / 2) else 0f
        val maxY = if (constrainToPage) min(mark.height / 2, mark.pageSize.height / 2) else 0f
        val corrected = mark.copy(center = Point(
            mark.center.x.coerceIn(maxX, mark.pageSize.width - maxX),
            mark.center.y.coerceIn(maxY, mark.pageSize.height - maxY),
        ))
        val marks = state.edits.marks
        val updated = if (marks.any { it.id == mark.id }) {
            marks.map { if (it.id == mark.id) corrected else it }
        } else marks + corrected
        change(state.edits.copy(marks = updated))
        current.value = current.value.copy(selected = mark.id, placement = null, textRequest = null)
    }

    fun delete(mark: Mark) {
        change(current.value.edits.copy(marks = current.value.edits.marks.filterNot { it.id == mark.id }))
        current.value = current.value.copy(selected = null)
    }

    fun description(text: String) { change(current.value.edits.copy(description = text.trim())) }

    fun note(page: Int, existing: PageNote?, text: String) {
        val notes = current.value.edits.notes
        val next = when {
            text.isBlank() -> notes.filterNot { it.id == existing?.id }
            existing == null -> notes + PageNote(page, text.trim())
            else -> notes.map { if (it.id == existing.id) it.copy(text = text.trim()) else it }
        }
        change(current.value.edits.copy(notes = next))
    }

    private fun change(edits: Edits) {
        val state = current.value
        if (state.working != null || state.edits == edits) return
        undo.addLast(state.edits)
        if (undo.size > 60) undo.removeFirst()
        redo.clear()
        apply(edits)
    }

    fun undo() {
        if (current.value.working != null) return
        val edits = undo.removeLastOrNull() ?: return
        redo.addLast(current.value.edits)
        current.value = current.value.copy(selected = null)
        apply(edits)
    }

    fun redo() {
        if (current.value.working != null) return
        val edits = redo.removeLastOrNull() ?: return
        undo.addLast(current.value.edits)
        current.value = current.value.copy(selected = null)
        apply(edits)
    }

    private fun apply(edits: Edits) {
        val state = current.value
        val uri = state.pdf?.uri ?: return
        current.value = state.copy(edits = edits, canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty(),
            saved = edits == savedEdits)
        val finished = CompletableDeferred<Unit>()
        latestWrite = finished
        if (writes.trySend(DraftWrite(uri, edits, finished)).isFailure) {
            persistFailed = true
            finished.complete(Unit)
        }
    }

    fun saveName(): String {
        val title = current.value.pdf?.title ?: "Document.pdf"
        return title.replace(Regex("(?i)\\.pdf$"), "") + " edited.pdf"
    }

    fun saveAgain(): Boolean {
        val target = saveTarget ?: return false
        save(target, saveAs = false)
        return true
    }

    fun save(uri: Uri, saveAs: Boolean = true) = operation("Saving PDF…") {
        val pdf = current.value.pdf ?: return@operation
        val edits = current.value.edits
        require(uri != pdf.uri) { "Choose a new file to preserve the original PDF." }
        withContext(Dispatchers.IO) {
            val copy = files.uniqueShareFile(saveName())
            try {
                files.export(pdf, edits, copy)
                files.writeDestination(copy, uri, replace = !saveAs)
            } finally {
                copy.delete()
                copy.parentFile?.delete()
            }
        }
        saveTarget = uri
        savedEdits = edits
        current.value = current.value.copy(saved = true)
        message(if (saveAs) "PDF exported successfully." else "PDF saved successfully.")
    }

    fun share(original: Boolean) = operation("Preparing PDF to share…") {
        val pdf = current.value.pdf ?: return@operation
        val edits = current.value.edits
        val context = getApplication<Application>()
        val title = if (original) pdf.title else saveName()
        val saved = saveTarget?.takeIf { !original && savedEdits == edits }
        val file = withContext(Dispatchers.IO) {
            files.uniqueShareFile(title).also { output ->
                try {
                    if (original) pdf.file.copyTo(output, overwrite = true)
                    else if (saved == null || runCatching { files.copySavedPdf(saved, output) }.isFailure) {
                        files.export(pdf, edits, output)
                    }
                } catch (error: Exception) {
                    output.delete()
                    output.parentFile?.delete()
                    throw error
                }
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        events.send(EditorEvent.Share(uri, title, if (original) pdf.embedded.description else edits.description))
    }

    fun message(text: String) { events.trySend(EditorEvent.Message(text)) }

    private fun operation(progress: String, task: suspend () -> Unit) {
        if (current.value.working != null) return
        current.value = current.value.copy(working = progress)
        viewModelScope.launch {
            try {
                task()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                message("Access denied. Select an accessible, unlocked file and try again.")
            } catch (_: OutOfMemoryError) {
                message("This document or image exceeds the memory available for this operation.")
            } catch (error: Exception) {
                val detail = error.localizedMessage?.lineSequence()?.firstOrNull()?.take(130)
                message(if (detail.isNullOrBlank()) "The operation could not be completed." else detail)
            } finally {
                current.value = current.value.copy(working = null)
            }
        }
    }

    override fun onCleared() {
        writes.close()
        val pdf = current.value.pdf
        if (pdf != null) java.util.concurrent.Executors.newSingleThreadExecutor().let { executor ->
            executor.execute(pdf::close)
            executor.shutdown()
        }
    }
}
