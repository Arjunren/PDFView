package com.arjunrenvon.pdfview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.min

private val palette = listOf(
    "Navy" to 0xFF102444.toInt(), "Black" to 0xFF161616.toInt(), "Blue" to 0xFF265DC5.toInt(),
    "Red" to 0xFFB6243A.toInt(), "Green" to 0xFF146A4D.toInt(), "Purple" to 0xFF7039A0.toInt(),
)

@Composable
internal fun TextAnnotationDialog(request: TextRequest, dismiss: () -> Unit, apply: (TextStyle) -> Unit) {
    val original = (request.existing?.content as? MarkContent.Text)?.style ?: TextStyle()
    var text by rememberSaveable { mutableStateOf(original.text) }
    var size by rememberSaveable { mutableStateOf(original.size.toString().removeSuffix(".0")) }
    var color by rememberSaveable { mutableIntStateOf(original.color) }
    var bold by rememberSaveable { mutableStateOf(original.bold) }
    var italic by rememberSaveable { mutableStateOf(original.italic) }
    val validSize = size.toFloatOrNull()?.takeIf { it in 6f..144f }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (request.existing == null) "Add text" else "Edit text") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(
                    text, { if (it.length <= 4000) text = it }, Modifier.fillMaxWidth(),
                    label = { Text("Annotation text") }, minLines = 2, maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(size, { if (it.length <= 7) size = it }, Modifier.weight(1f),
                        label = { Text("Size (pt)") }, isError = validSize == null, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    FilledTonalIconToggleButton(checked = bold, onCheckedChange = { bold = it }) {
                        Icon(Icons.Outlined.FormatBold, "Bold")
                    }
                    FilledTonalIconToggleButton(checked = italic, onCheckedChange = { italic = it }) {
                        Icon(Icons.Outlined.FormatItalic, "Italic")
                    }
                }
                Text("Text color", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    palette.forEach { (label, value) ->
                        Box(Modifier.size(36.dp).semantics {
                            contentDescription = label
                            selected = color == value
                        }.clip(CircleShape).clickable(role = Role.RadioButton) { color = value }
                            .padding(4.dp), contentAlignment = Alignment.Center) {
                            val ring = if (color == value) MaterialTheme.colorScheme.primary else Color.Transparent
                            Box(Modifier.fillMaxSize().border(2.dp, ring, CircleShape).padding(4.dp)
                                .background(Color(value), CircleShape))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = text.isNotBlank() && validSize != null, onClick = {
                validSize?.let { apply(TextStyle(text.trimEnd(), it, color, bold, italic)) }
            }) { Text(if (request.existing == null) "Place text" else "Apply") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun SignatureDialog(
    saved: List<SavedSignature>,
    dismiss: () -> Unit,
    deleteSaved: (String) -> Unit,
    useSaved: (Signature) -> Unit,
    insert: (Signature, Boolean) -> Unit,
) {
    var encoded by rememberSaveable { mutableStateOf("") }
    var preview by rememberSaveable { mutableStateOf(false) }
    var library by rememberSaveable { mutableStateOf(false) }
    var rememberSignature by rememberSaveable { mutableStateOf(true) }
    var current by remember { mutableStateOf(emptyList<Point>()) }
    val strokes = remember(encoded) {
        if (encoded.isBlank()) emptyList()
        else Signature.fromJson(org.json.JSONObject(encoded)).strokes
    }
    val signature = remember(strokes) { normalizeSignature(strokes) }
    if (library) {
        AlertDialog(onDismissRequest = { library = false }, title = { Text("Saved signatures") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (saved.isEmpty()) Text("No saved signatures")
                saved.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { useSaved(item.signature) }.padding(7.dp)) {
                            Canvas(Modifier.fillMaxWidth().height(45.dp).background(Color.White, RoundedCornerShape(8.dp))) {
                                val width = min(size.width * .8f, size.height * .8f * item.signature.ratio)
                                val height = width / item.signature.ratio
                                val canvas = drawContext.canvas.nativeCanvas
                                canvas.save()
                                canvas.translate((size.width - width) / 2, (size.height - height) / 2)
                                AnnotationDrawing.ink(canvas, item.signature, width, height)
                                canvas.restore()
                            }
                            Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
                                java.text.DateFormat.SHORT).format(java.util.Date(item.created)),
                                style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { deleteSaved(item.id) }) {
                            Icon(Icons.Outlined.DeleteOutline, "Delete saved signature")
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { library = false }) { Text("Back") } })
        return
    }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(if (preview) "Preview signature" else "Draw signature") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (!preview) Text("Sign with your finger or stylus.", style = MaterialTheme.typography.bodyMedium)
                val pad = RoundedCornerShape(12.dp)
                val appendStroke by rememberUpdatedState<(List<Point>) -> Unit> { next ->
                    encoded = Signature(strokes + listOf(next), 1f).toJson().toString()
                }
                val strokeModifier = if (preview) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fun point(x: Float, y: Float) = Point(
                            (x / size.width).coerceIn(0f, 1f) * 1000,
                            (y / size.height).coerceIn(0f, 1f) * 460,
                        )
                        val samples = mutableListOf(point(down.position.x, down.position.y))
                        current = samples.toList()
                        down.consume()
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val next = point(change.position.x, change.position.y)
                            if (samples.last() != next && samples.size < 4000) {
                                samples += next
                                current = samples.toList()
                            }
                            change.consume()
                        }
                        appendStroke(samples.toList())
                        current = emptyList()
                    }
                }
                Canvas(Modifier.widthIn(max = 295.dp).fillMaxWidth().aspectRatio(1000f / 460f).clip(pad).background(Color.White)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, pad)
                    .semantics { contentDescription = if (preview) "Signature preview" else "Signature drawing area" }
                    .then(strokeModifier)) {
                    if (preview && signature != null) {
                        val inkWidth = min(size.width * .83f, size.height * .75f * signature.ratio)
                        val inkHeight = inkWidth / signature.ratio
                        val canvas = drawContext.canvas.nativeCanvas
                        canvas.save()
                        canvas.translate((size.width - inkWidth) / 2, (size.height - inkHeight) / 2)
                        AnnotationDrawing.ink(canvas, signature, inkWidth, inkHeight)
                        canvas.restore()
                    } else {
                        drawLine(Color(0xFFDFE7F5), Offset(12.dp.toPx(), size.height * .73f),
                            Offset(size.width - 12.dp.toPx(), size.height * .73f))
                        (strokes + listOf(current)).filter { it.isNotEmpty() }.forEach { stroke ->
                            val first = stroke.first()
                            val unitX = size.width / 1000
                            val unitY = size.height / 460
                            if (stroke.size == 1) drawCircle(Navy, 1.6.dp.toPx(), Offset(first.x * unitX, first.y * unitY))
                            else {
                                val path = Path().apply {
                                    moveTo(first.x * unitX, first.y * unitY)
                                    for (index in 1 until stroke.size) lineTo(stroke[index].x * unitX, stroke[index].y * unitY)
                                }
                                drawPath(path, Navy, style = Stroke(2.8.dp.toPx(), cap = StrokeCap.Round))
                            }
                        }
                    }
                }
                if (preview) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = rememberSignature, onCheckedChange = { rememberSignature = it })
                        Text("Save for reuse", Modifier.clickable { rememberSignature = !rememberSignature })
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { encoded = "" }, enabled = strokes.isNotEmpty()) { Text("Clear") }
                        if (saved.isNotEmpty()) TextButton(onClick = { library = true }) { Text("Saved signatures") }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = signature != null, onClick = {
                if (preview) signature?.let { insert(it, rememberSignature) } else preview = true
            }) { Text(if (preview) "Use signature" else "Preview") }
        },
        dismissButton = {
            TextButton(onClick = { if (preview) preview = false else dismiss() }) { Text(if (preview) "Back" else "Cancel") }
        },
    )
}

@Composable
internal fun NotesDialog(
    page: Int,
    edits: Edits,
    dismiss: () -> Unit,
    description: (String) -> Unit,
    update: (Int, PageNote?, String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(edits.description) }
    var noteId by rememberSaveable { mutableStateOf<String?>(null) }
    var noteText by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    val pageNotes = edits.notes.filter { it.page == page }
    val note = pageNotes.firstOrNull { it.id == noteId }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text("Description & notes") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { if (it.length <= 4000) text = it }, label = { Text("Document description") },
                    supportingText = { Text("Included when sharing the edited copy.") },
                    modifier = Modifier.fillMaxWidth(), maxLines = 4)
                if (text.isNotEmpty()) TextButton(onClick = { text = "" }) { Text("Clear description") }
                HorizontalDivider()
                Text("Page ${page + 1} notes", style = MaterialTheme.typography.titleSmall)
                pageNotes.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { noteId = item.id; noteText = item.text; editing = true }) {
                            Icon(Icons.Outlined.Edit, "Edit note")
                        }
                        IconButton(onClick = {
                            update(page, item, "")
                            if (item.id == noteId) { noteId = null; noteText = ""; editing = false }
                        }) { Icon(Icons.Outlined.DeleteOutline, "Delete note") }
                    }
                }
                if (editing) {
                    OutlinedTextField(noteText, { if (it.length <= 4000) noteText = it }, label = { Text("Page note") },
                        modifier = Modifier.fillMaxWidth(), maxLines = 4)
                    TextButton(enabled = noteText.isNotBlank(), onClick = {
                        update(page, note, noteText)
                        noteId = null
                        noteText = ""
                        editing = false
                    }) { Text("Save note") }
                } else {
                    TextButton(onClick = { editing = true; noteId = null; noteText = "" }) { Text("Add page note") }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (editing && noteText.isNotBlank()) update(page, note, noteText)
                description(text)
                dismiss()
            }) { Text("Done") }
        },
    )
}
