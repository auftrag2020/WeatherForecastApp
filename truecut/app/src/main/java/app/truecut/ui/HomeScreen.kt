package app.truecut.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.truecut.EditorModel
import app.truecut.Settings
import app.truecut.Thumbs
import app.truecut.clock
import app.truecut.edit.CodecChoice
import app.truecut.edit.Fidelity
import app.truecut.edit.Project

@Composable
fun HomeScreen(m: EditorModel, s: Settings, pick: () -> Unit) {
    var settings by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(m.note) { m.note?.let { snackbar.showSnackbar(it.text); m.note = null } }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(Modifier.statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("TrueCut", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                IconButton({ settings = true }) { Icon(Icons.Filled.Settings, "Settings") }
            }
        },
    ) { room ->
        LazyColumn(Modifier.fillMaxSize().padding(room), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Text("Edits videos in their original resolution, frame rate and quality.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(pick, Modifier.fillMaxWidth().padding(top = 20.dp), enabled = !m.loading) {
                    Icon(Icons.Filled.Add, null, Modifier.size(20.dp)); Text("New video", Modifier.padding(8.dp))
                }
                TextButton(m::addBlack, Modifier.fillMaxWidth().padding(bottom = 12.dp), enabled = !m.loading) { Text("Start with a black clip") }
                if (m.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (m.projects.isNotEmpty()) item { Text("Projects", Modifier.padding(bottom = 4.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall) }
            items(m.projects, { it.id }) { p ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { m.open(p) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val context = LocalContext.current
                    val first = p.clips.firstOrNull()
                    val picture by produceState<Bitmap?>(null, first) { value = first?.let { Thumbs.load(context, it.uri, it.start) } }
                    Box(Modifier.size(72.dp, 56.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "${clock(p.length)}, ${DateUtils.getRelativeTimeSpanString(p.changed, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    IconButton({ deleting = p }) { Icon(Icons.Filled.Delete, "Delete ${p.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    deleting?.let { p ->
        AlertDialog(
            { deleting = null }, { TextButton({ deleting = null; m.delete(p.id) }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
            title = { Text("Delete this project?") }, text = { Text("Your original videos and finished exports stay on the phone.") },
        )
    }
    if (settings) SettingsDialog(s, { m.settings.update(it) }) { settings = false }
}

@Composable
fun SettingsDialog(s: Settings, change: ((Settings) -> Settings) -> Unit, close: () -> Unit) = AlertDialog(
    close, { TextButton(close) { Text("Close") } }, title = { Text("Settings") },
    text = {
        Column {
            Toggle("Snap cuts to copy points", s.snap, "Moves cuts slightly, usually by less than a second, so that nothing has to be re-encoded.") { v -> change { it.copy(snap = v) } }
            Choice("Quality when re-encoding", s.fidelity, Fidelity.entries, { it.label }, { it.hint }) { v -> change { it.copy(fidelity = v) } }
            Choice("Codec when re-encoding", s.codec, CodecChoice.entries, { it.label }) { v -> change { it.copy(codec = v) } }
            OutlinedTextField(s.filePrefix, { v -> change { it.copy(filePrefix = v) } }, Modifier.padding(16.dp).fillMaxWidth(), label = { Text("File names start with") }, singleLine = true)
            Text("TrueCut ${app.truecut.ExportService.version(LocalContext.current)}", Modifier.padding(horizontal = 16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    },
)
