package app.truecut.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.truecut.ExportState
import app.truecut.Settings
import app.truecut.edit.CodecChoice
import app.truecut.edit.ExportPlan
import app.truecut.edit.Fidelity
import app.truecut.edit.MediaFacts
import app.truecut.edit.Project
import app.truecut.edit.Way
import app.truecut.edit.codecLabel
import app.truecut.edit.differences
import app.truecut.edit.fpsLabel
import app.truecut.edit.onKeyframe
import app.truecut.media.Heard
import kotlin.math.roundToInt

interface ExportActions {
    fun back()
    fun start()
    fun cancel()
    fun change(edit: (Settings) -> Settings)
    fun snapAll()
    fun play()
    fun share()
    fun again()
}

@Composable
fun ExportScreen(p: Project, plan: ExportPlan, s: Settings, state: ExportState, facts: (String) -> MediaFacts?, act: ExportActions) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(act::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to the editor") }
            Text("Export", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            when (state) {
                is ExportState.Done -> Finished(state.result.plan, state.result.facts, state.result.hearing, p, facts)
                else -> Overview(p, plan, s, facts, state is ExportState.Idle || state is ExportState.Failed, act)
            }
            if (state is ExportState.Failed) {
                Text(state.message, Modifier.padding(4.dp, 20.dp, 4.dp, 4.dp), MaterialTheme.colorScheme.error)
                if (state.details.isNotEmpty()) {
                    val context = LocalContext.current
                    OutlinedButton({ context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("TrueCut", state.details)) }) { Text("Copy error details") }
                    SelectionContainer { Text(state.details, Modifier.padding(4.dp, 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                ExportState.Idle, is ExportState.Failed -> Button(act::start, Modifier.fillMaxWidth()) { Text(if (state is ExportState.Failed) "Try again" else "Export video", Modifier.padding(6.dp)) }
                is ExportState.Running -> {
                    Row {
                        Text(if (plan.exact) "Copying" else "Exporting", Modifier.weight(1f))
                        Text("${(state.progress * 100).roundToInt()} %")
                    }
                    LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("You can leave the app while it works.", Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        TextButton(act::cancel) { Text("Cancel") }
                    }
                }
                is ExportState.Done -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(act::play, Modifier.weight(1f)) { Text("Play", Modifier.padding(6.dp)) }
                        Button(act::share, Modifier.weight(1f)) { Text("Share", Modifier.padding(6.dp)) }
                    }
                    OutlinedButton(act::again, Modifier.fillMaxWidth()) { Text("Back to editing", Modifier.padding(6.dp)) }
                }
            }
        }
    }
}

@Composable
private fun Headline(color: Color, title: String, text: String) = Surface(color = color.copy(alpha = .14f), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(color, CircleShape))
            Text(title, Modifier.padding(start = 8.dp), color, style = MaterialTheme.typography.titleMedium)
        }
        Text(text, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Overview(p: Project, plan: ExportPlan, s: Settings, facts: (String) -> MediaFacts?, editable: Boolean, act: ExportActions) {
    val soundNote = when (plan.sound) {
        Way.COPY -> " The sound is copied too."
        Way.ENCODE -> " The sound is mixed anew at ${plan.soundBitrate / 1000} kbit/s because of: ${plan.soundReasons.joinToString(", ").lowercase()}."
        Way.NONE -> " The video has no sound."
    }
    if (plan.exact) Headline(Exact, "Exact copy", "The original picture data is copied bit for bit, so there is no quality loss at all.$soundNote")
    else Headline(Encoded, "Needs re-encoding", "These edits change the picture, so it has to be encoded again. " + (if (p.clips.any { !it.crop.isAll }) "The cropped part keeps its original pixels and frame rate." else if (p.clips.all { facts(it.uri)?.video?.still == true }) "" else "Resolution and frame rate stay the same.") + soundNote)
    if (!plan.exact) Section("Why") {
        plan.pictureReasons.forEach { Text("•  $it", Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        val offPoints = p.clips.any { c -> facts(c.uri)?.video?.let { !onKeyframe(c, it) } == true }
        if (offPoints && plan.pictureReasons.all { "copy points" in it } && editable) TextButton(act::snapAll, Modifier.padding(horizontal = 4.dp)) { Text("Move the cuts slightly for an exact copy") }
    }
    Section("The finished video") {
        Fact("Resolution", "${plan.width} × ${plan.height}")
        Fact("Frame rate", "${fpsLabel(plan.fps)} fps")
        Fact("Codec", if (plan.exact) codecLabel(facts(p.clips[0].uri)?.video?.mime ?: "") else codecLabel(plan.mimes[0]))
        if (!plan.exact) Fact("Bitrate", "about ${mbits(plan.bitrate)}")
        if (plan.hdr) Fact("HDR", "kept, if your phone can encode it".takeIf { !plan.exact } ?: "kept")
        Fact("File size", "about " + Formatter.formatShortFileSize(LocalContext.current, plan.estimatedBytes))
    }
    if (!plan.exact && editable) Section("Encoding") {
        Choice("Quality", s.fidelity, Fidelity.entries, { it.label }, { it.hint }) { v -> act.change { it.copy(fidelity = v) } }
        Choice("Codec", s.codec, CodecChoice.entries, { it.label }) { v -> act.change { it.copy(codec = v) } }
    }
}

@Composable
private fun Finished(plan: ExportPlan, made: MediaFacts, hearing: Heard, p: Project, facts: (String) -> MediaFacts?) {
    val v = made.video ?: return
    val problems = differences(plan, v) + listOfNotNull(
        when (hearing) {
            Heard.LOST -> "The phone can't hear any sound in the new video, although the original has some."
            Heard.SOURCE_SILENT -> "The new video is silent, because the sound of the original is silent too."
            else -> null
        },
    )
    if (problems.isEmpty()) Headline(Exact, "Your video is ready", if (plan.exact) "An exact copy of the original picture. It is in your gallery, in Movies/TrueCut." else "Checked after the export: resolution and frame rate are as planned. It is in your gallery, in Movies/TrueCut.")
    else Headline(Encoded, "Ready, but not as planned", problems.joinToString(" "))
    val before = p.clips.mapNotNull { facts(it.uri)?.video?.takeIf { v -> !v.still } }.maxByOrNull { it.width.toLong() * it.height } ?: return
    Section("Compared with the original") {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text("", Modifier.weight(1f)); Head("Original"); Head("Exported")
        }
        Both("Resolution", "${before.shownWidth} × ${before.shownHeight}", "${v.shownWidth} × ${v.shownHeight}")
        Both("Frame rate", "${fpsLabel(before.fps)} fps", "${fpsLabel(v.fps)} fps")
        Both("Codec", codecLabel(before.mime), codecLabel(v.mime))
        Both("Bitrate", mbits(before.bitrate), mbits(v.bitrate))
        val sound = p.clips.any { facts(it.uri)?.sound != null }
        Both("Sound", if (!sound) "none" else if (hearing == Heard.SOURCE_SILENT) "silent" else "yes", when (hearing) { Heard.YES -> "yes, checked"; Heard.NOTHING_THERE -> "none"; else -> "silent" })
        if (before.hdr) Both("HDR", "yes", if (v.hdr) "yes" else "no")
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Head(text: String) = Text(text, Modifier.weight(1.2f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)

@Composable
private fun Both(name: String, before: String, after: String) = Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
    Text(name, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    Text(before, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium)
    Text(after, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Fact(name: String, value: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
    Text(name, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value)
}

private fun mbits(rate: Int) = if (rate < 10_000_000) String.format(java.util.Locale.ROOT, "%.1f Mbit/s", rate / 1e6) else "${(rate / 1e6).roundToInt()} Mbit/s"
