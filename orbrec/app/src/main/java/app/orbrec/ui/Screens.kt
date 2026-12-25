package app.orbrec.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.orbrec.BallFace
import app.orbrec.R
import app.orbrec.Recording
import app.orbrec.Settings
import app.orbrec.State
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface Actions {
    fun start()
    fun stop()
    fun pause()
    fun resume()
    fun setBall(on: Boolean)
    fun change(edit: (Settings) -> Settings)
    fun play(r: Recording)
    fun share(r: Recording)
    fun delete(r: Recording)
    fun allowNotifications()
}

fun clockText(ms: Long): String = DateUtils.formatElapsedTime(ms / 1000)

@Composable
fun MainScreen(s: Settings, state: State, recordings: List<Recording>, effective: String, notificationsOff: Boolean, actions: Actions, firstTab: Int = 0) {
    var tab by rememberSaveable { mutableIntStateOf(firstTab) }
    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(painterResource(R.drawable.ic_record), null, Modifier.size(24.dp)) }, label = { Text("Record") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(painterResource(R.drawable.ic_film), null, Modifier.size(24.dp)) }, label = { Text("Videos") })
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
        },
    ) { inner ->
        Box(Modifier.padding(inner).fillMaxSize(), Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 640.dp)) {
                when (tab) {
                    0 -> RecordScreen(s, state, effective, notificationsOff, actions)
                    1 -> VideosScreen(recordings, actions)
                    else -> SettingsScreen(s, effective, actions::setBall, actions::change)
                }
            }
        }
    }
}

@Composable
private fun RecordScreen(s: Settings, state: State, effective: String, notificationsOff: Boolean, actions: Actions) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(28.dp))
        val recording = state as? State.Recording
        val name = when (state) { State.Idle -> "Start recording"; is State.Countdown -> "Cancel"; is State.Recording -> "Stop recording"; State.Saving -> "Saving" }
        Orb(
            s.ballColor, 176.dp, face = if (state == State.Idle) BallFace.READY else BallFace.RECORDING,
            modifier = Modifier.clip(CircleShape).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, enabled = state != State.Saving) {
                if (state == State.Idle) actions.start() else actions.stop()
            }.semantics { contentDescription = name },
        )
        Spacer(Modifier.height(20.dp))
        if (recording != null) {
            Text(clockText(recording.lengthMs), fontSize = 44.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "${recording.info}, ${Formatter.formatShortFileSize(LocalContext.current, recording.bytes)}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton({ if (recording.paused) actions.resume() else actions.pause() }, Modifier.padding(top = 12.dp)) {
                Text(if (recording.paused) "Resume" else "Pause")
            }
        } else {
            Text(
                when (state) { State.Idle -> "Tap to record"; is State.Countdown -> "Starting"; else -> "Saving" },
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
            )
            Text(effective, Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(28.dp))
        if (state == State.Idle) {
            Group {
                MaxToggle(s.max) { v -> actions.change { it.copy(max = v) } }
                if (!s.max) {
                    Segments("Resolution", s.resolution, listOf(720 to "720p", 1080 to "1080p", 1440 to "2K", 0 to "Screen")) { v -> actions.change { it.copy(resolution = v) } }
                    Segments("Frames per second", s.fps, listOf(30 to "30", 60 to "60", 120 to "120", 0 to "Screen")) { v -> actions.change { it.copy(fps = v) } }
                }
                Toggle("Phone sound", s.sound, "Without the microphone") { v -> actions.change { it.copy(sound = v) } }
                Toggle("Floating ball", s.ball, "While recording: ${s.ballWhileRecording.label.lowercase()}", actions::setBall)
            }
            if (notificationsOff) {
                Spacer(Modifier.height(12.dp))
                Group { Tap("Allow notifications", "You need them to stop a recording from outside the app while the ball is invisible.", actions::allowNotifications) }
            }
        }
    }
}

@Composable
private fun Segments(title: String, value: Int, options: List<Pair<Int, String>>, change: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, (v, label) ->
                SegmentedButton(v == value, { change(v) }, SegmentedButtonDefaults.itemShape(i, options.size), icon = {}) { Text(label, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun VideosScreen(recordings: List<Recording>, actions: Actions) {
    var asked by remember { mutableStateOf<Recording?>(null) }
    if (recordings.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("No recordings yet", style = MaterialTheme.typography.titleLarge)
            Text("They appear here and in your gallery, in the folder Movies/OrbRec.", Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { Spacer(Modifier.height(12.dp)) }
        items(recordings, key = { it.uri }) { r ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { actions.play(r) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Thumbnail(r)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(r.name.removeSuffix(".mp4"), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    val size = Formatter.formatShortFileSize(LocalContext.current, r.bytes)
                    Text("${clockText(r.seconds * 1000)}, ${r.width} × ${r.height}, $size", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ actions.share(r) }) { Icon(Icons.Default.Share, "Share") }
                IconButton({ asked = r }) { Icon(Icons.Default.Delete, "Delete") }
            }
        }
    }
    asked?.let { r ->
        AlertDialog(
            { asked = null },
            confirmButton = { TextButton({ asked = null; actions.delete(r) }) { Text("Delete") } },
            dismissButton = { TextButton({ asked = null }) { Text("Keep") } },
            title = { Text("Delete this recording?") }, text = { Text(r.name) },
        )
    }
}

@Composable
private fun Thumbnail(r: Recording) {
    val context = LocalContext.current
    val picture by produceState<Bitmap?>(null, r.uri) {
        value = withContext(Dispatchers.IO) { try { context.contentResolver.loadThumbnail(r.uri, Size(320, 320), null) } catch (_: Exception) { null } }
    }
    Box(Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Icon(painterResource(R.drawable.ic_film), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
