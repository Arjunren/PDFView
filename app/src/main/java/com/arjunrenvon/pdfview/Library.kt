package com.arjunrenvon.pdfview

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun Library(state: EditorState, browse: () -> Unit, open: (Uri) -> Unit, settings: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
            contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.brand_mark), null, Modifier.size(43.dp)
                        .clip(RoundedCornerShape(13.dp)).background(Navy))
                    Text("PDFView", style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold, letterSpacing = (-.8).sp,
                        modifier = Modifier.weight(1f).padding(start = 11.dp))
                    OutlinedIconButton(onClick = settings, enabled = state.working == null) {
                        Icon(Icons.Outlined.Settings, "Settings", Modifier.size(21.dp))
                    }
                }
            }
            item { OpenCard(browse, state.working == null) }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent PDFs", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = browse, enabled = state.working == null, contentPadding = PaddingValues(7.dp)) {
                        Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Browse files")
                    }
                }
            }
            if (state.recent.isEmpty()) item {
                OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(21.dp),
                    colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.History, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Spacer(Modifier.height(11.dp))
                        Text("No recent PDFs", style = MaterialTheme.typography.titleMedium)
                        Text("Open a PDF to see it here.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            } else items(state.recent, key = Recent::uri) { recent ->
                Surface(shape = RoundedCornerShape(17.dp), color = MaterialTheme.colorScheme.surface,
                    border = CardDefaults.outlinedCardBorder()) {
                    Row(Modifier.fillMaxWidth().clickable(enabled = state.working == null) { open(Uri.parse(recent.uri)) }
                        .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(43.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.PictureAsPdf, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(recent.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(recent.seen)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenCard(browse: () -> Unit, enabled: Boolean) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(27.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF102444), Color(0xFF1B3C6C)))),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(size.width * .88f, size.height * .44f)
            listOf(58f, 77f, 99f, 124f).forEach { radius ->
                drawCircle(Color(0xFF97BDFD).copy(alpha = .15f), radius.dp.toPx(), center, style = Stroke(1.dp.toPx()))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val showMark = maxWidth >= 320.dp
            if (showMark) Image(painterResource(R.drawable.brand_mark), null, Modifier.align(Alignment.CenterEnd)
                .padding(end = 6.dp).size(if (maxWidth > 500.dp) 158.dp else 103.dp))
            Column(Modifier.padding(start = 22.dp, top = 25.dp, bottom = 23.dp,
                end = if (showMark) 102.dp else 22.dp)) {
                Text("Your PDF workspace", color = Color.White, style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, letterSpacing = (-.45).sp)
                Text("Read, annotate, and sign PDFs.", color = Color(0xFFD6E4FE),
                    modifier = Modifier.padding(top = 7.dp), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(20.dp))
                Button(onClick = browse, enabled = enabled, colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFE2ECFF), contentColor = Navy,
                )) {
                    Icon(Icons.Outlined.FolderOpen, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open PDF", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun SettingsDialog(state: EditorState, model: EditorModel, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, icon = { Icon(Icons.Outlined.Settings, null) },
        title = { Text("Settings") }, text = {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Dark appearance", style = MaterialTheme.typography.titleSmall)
                        Text("Changes the app interface.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = state.dark, onCheckedChange = model::theme)
                }
                HorizontalDivider(Modifier.padding(vertical = 9.dp))
                TextButton(onClick = model::clearRecent, enabled = state.recent.isNotEmpty()) { Text("Clear recent PDFs") }
                HorizontalDivider(Modifier.padding(vertical = 9.dp))
                Text("PDFView ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleSmall)
                Text("Created by Arjunren Von", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }, confirmButton = { TextButton(onClick = dismiss) { Text("Done") } })
}
