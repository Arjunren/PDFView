package com.arjunrenvon.pdfview

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private enum class ReaderDialog { PAGE, SIGN, NOTES, SHARE }

@Composable
internal fun Reader(document: OpenPdf, state: EditorState, model: EditorModel, saveAs: () -> Unit, pickImage: () -> Unit) {
    var surface by remember(document) { mutableStateOf<PdfSurface?>(null) }
    var dialog by rememberSaveable { mutableStateOf<ReaderDialog?>(null) }
    var notesPage by rememberSaveable { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var fitMenu by remember { mutableStateOf(false) }
    val enabled = state.working == null
    val selected = state.edits.marks.firstOrNull { it.id == state.selected }
    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 55.dp).padding(end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ReaderIcon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to PDFs", enabled, model::close)
                    Column(Modifier.weight(1f).padding(end = 4.dp)) {
                        Text(document.title, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (state.saved) Text("Saved copy", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    ReaderIcon(Icons.Outlined.Save, "Save PDF", enabled) { if (!model.saveAgain()) saveAs() }
                    Box {
                        ReaderIcon(Icons.Outlined.MoreVert, "More PDF actions", enabled) { more = true }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = { Text("Save as…") }, leadingIcon = { Icon(Icons.Outlined.SaveAs, null) },
                                onClick = { more = false; saveAs() })
                            DropdownMenuItem(text = { Text("Undo") }, enabled = state.canUndo,
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Undo, null) },
                                onClick = { more = false; model.undo() })
                            DropdownMenuItem(text = { Text("Redo") }, enabled = state.canRedo,
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Redo, null) },
                                onClick = { more = false; model.redo() })
                        }
                    }
                    FilledTonalIconButton(onClick = { dialog = ReaderDialog.SHARE }, enabled = enabled,
                        modifier = Modifier.size(45.dp), shape = RoundedCornerShape(13.dp)) {
                        Icon(Icons.Outlined.Share, "Share PDF", Modifier.size(21.dp))
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ReaderIcon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Previous page",
                        enabled && state.page > 0) { surface?.goTo(state.page - 1) }
                    TextButton(onClick = { dialog = ReaderDialog.PAGE }, enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text("${state.page + 1} / ${document.count}", maxLines = 1)
                    }
                    ReaderIcon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next page",
                        enabled && state.page < document.count - 1) { surface?.goTo(state.page + 1) }
                    Spacer(Modifier.weight(1f))
                    ReaderIcon(Icons.Outlined.ZoomOut, "Zoom out", enabled) { surface?.zoomBy(1 / 1.25f) }
                    ReaderIcon(Icons.Outlined.ZoomIn, "Zoom in", enabled) { surface?.zoomBy(1.25f) }
                    Box {
                        ReaderIcon(Icons.Outlined.FitScreen, "Page fit options", enabled) { fitMenu = true }
                        DropdownMenu(expanded = fitMenu, onDismissRequest = { fitMenu = false }) {
                            DropdownMenuItem(text = { Text("Fit to width") },
                                onClick = { fitMenu = false; surface?.fitTo(Fit.WIDTH) })
                            DropdownMenuItem(text = { Text("Fit to page") },
                                onClick = { fitMenu = false; surface?.fitTo(Fit.PAGE) })
                        }
                    }
                }
            }
        }
        state.placement?.let { placement ->
            Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    val label = when (placement) {
                        Placement.Text -> "Tap the PDF to add text"
                        is Placement.Item -> when (placement.content) {
                            is MarkContent.Ink -> "Tap the PDF to place the signature"
                            is MarkContent.Photo -> "Tap the PDF to place the image"
                            is MarkContent.Text -> "Tap the PDF to add text"
                        }
                    }
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    ReaderIcon(Icons.Outlined.Close, "Cancel placement", enabled) { model.prepare(null) }
                }
            }
        }
        AndroidView(
            factory = { context ->
                PdfSurface(context, document, model.files, model.viewport, model::setViewport, model::tap,
                    model::editText, { model.put(it) }, model::message).also { surface = it }
            },
            modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
            onReset = null, onRelease = PdfSurface::release,
            update = { it.update(state.edits, state.selected, state.placement != null, state.dark) },
        )
        if (selected != null) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                Row(Modifier.fillMaxWidth().padding(start = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val label = when (selected.content) {
                            is MarkContent.Text -> "Text selected"
                            is MarkContent.Ink -> "Signature selected"
                            is MarkContent.Photo -> "Image selected"
                        }
                        Text(label, style = MaterialTheme.typography.labelLarge)
                        Text("Drag to move. Pull the corner to resize.", style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (selected.content is MarkContent.Text) {
                        ReaderIcon(Icons.Outlined.Edit, "Edit text", enabled) { model.editText(selected) }
                    } else {
                        ReaderIcon(Icons.AutoMirrored.Outlined.RotateRight, "Rotate annotation", enabled) {
                            model.put(selected.copy(rotation = (selected.rotation + 90f) % 360f))
                        }
                    }
                    ReaderIcon(Icons.Outlined.DeleteOutline, "Delete annotation", enabled) { model.delete(selected) }
                    ReaderIcon(Icons.Outlined.Close, "Deselect annotation", enabled) { model.prepare(null) }
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 7.dp, vertical = 5.dp)) {
                Tool(Icons.Outlined.TextFields, "Add text", Modifier.weight(1f), state.placement == Placement.Text, enabled) {
                    model.prepare(if (state.placement == Placement.Text) null else Placement.Text)
                }
                Tool(Icons.Outlined.Draw, "Signature", Modifier.weight(1f), enabled = enabled) { dialog = ReaderDialog.SIGN }
                Tool(Icons.Outlined.Image, "Image", Modifier.weight(1f), enabled = enabled, action = pickImage)
                Tool(Icons.AutoMirrored.Outlined.StickyNote2, "Notes", Modifier.weight(1f), enabled = enabled) {
                    notesPage = state.page
                    dialog = ReaderDialog.NOTES
                }
            }
        }
    }
    state.textRequest?.let { request ->
        key(request) { TextAnnotationDialog(request, model::dismissText, model::applyText) }
    }
    val dismiss = { dialog = null }
    when (dialog) {
        ReaderDialog.PAGE -> PagePicker(state.page, document.count, dismiss) {
            surface?.goTo(it)
            dismiss()
        }
        ReaderDialog.SIGN -> SignatureDialog(state.signatures, dismiss, model::forgetSignature, {
            model.prepare(Placement.Item(MarkContent.Ink(it)))
            dismiss()
        }) { signature, remember ->
            model.newSignature(signature, remember)
            dismiss()
        }
        ReaderDialog.NOTES -> NotesDialog(notesPage, state.edits, dismiss, model::description, model::note)
        ReaderDialog.SHARE -> ShareDialog(dismiss) {
            dismiss()
            model.share(it)
        }
        null -> Unit
    }
}

@Composable
private fun ReaderIcon(icon: ImageVector, label: String, enabled: Boolean, action: () -> Unit) {
    IconButton(onClick = action, enabled = enabled) { Icon(icon, label, Modifier.size(22.dp)) }
}

@Composable
private fun Tool(icon: ImageVector, title: String, modifier: Modifier, active: Boolean = false,
                 enabled: Boolean, action: () -> Unit) {
    TextButton(
        onClick = action, enabled = enabled, modifier = modifier.heightIn(min = 53.dp),
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
            contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        ), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 1.dp, vertical = 4.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(22.dp))
            Spacer(Modifier.height(3.dp))
            Text(title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PagePicker(page: Int, count: Int, dismiss: () -> Unit, go: (Int) -> Unit) {
    var input by rememberSaveable { mutableStateOf((page + 1).toString()) }
    val target = input.toIntOrNull()?.takeIf { it in 1..count }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Go to page") }, text = {
        OutlinedTextField(input, { input = it.filter(Char::isDigit).take(9) }, singleLine = true,
            label = { Text("Page number") }, supportingText = { Text("Enter a number from 1 to $count") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }, confirmButton = { Button(enabled = target != null, onClick = { target?.let { go(it - 1) } }) { Text("Go") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun ShareDialog(dismiss: () -> Unit, share: (Boolean) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, icon = { Icon(Icons.Outlined.Share, null) },
        title = { Text("Share PDF") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { share(false) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Share edited copy")
                }
                OutlinedButton(onClick = { share(true) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Share original")
                }
            }
        }, confirmButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
