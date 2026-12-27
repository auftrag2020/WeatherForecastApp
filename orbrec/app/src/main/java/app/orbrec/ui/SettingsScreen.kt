package app.orbrec.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.orbrec.BallAction
import app.orbrec.BallFace
import app.orbrec.BallPainter
import app.orbrec.BallWhileRecording
import app.orbrec.Codec
import app.orbrec.Direction
import app.orbrec.Look
import app.orbrec.Quality
import app.orbrec.Settings

val resolutions = listOf(480, 720, 1080, 1440, 0)
fun resolutionName(r: Int) = when (r) { 0 -> "Like the screen"; 1440 -> "2K (1440p)"; else -> "${r}p" }

private val ballColors = listOf(
    0xffff4d5e to "Red", 0xffff8a3d to "Orange", 0xfff2b900 to "Yellow", 0xff2fb56a to "Green",
    0xff18a8b8 to "Teal", 0xff3d7bff to "Blue", 0xff8b5cf6 to "Violet", 0xff5b5868 to "Grey",
)

@Composable
fun Orb(color: Int, size: Dp, opacity: Int = 100, face: BallFace = BallFace.READY, modifier: Modifier = Modifier) {
    val painter = remember { BallPainter() }
    Canvas(modifier.size(size)) { drawIntoCanvas { painter.draw(it.nativeCanvas, this.size.width, color, opacity, face) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(s: Settings, effective: String, setBall: (Boolean) -> Unit, change: ((Settings) -> Settings) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Section("Video") {
            MaxToggle(s.max) { v -> change { it.copy(max = v) } }
            if (!s.max) {
                Choice("Resolution", s.resolution, resolutions, ::resolutionName) { v -> change { it.copy(resolution = v) } }
                Choice("Frames per second", s.fps, listOf(0, 120, 90, 60, 30, 24, 15), { if (it == 0) "Like the screen" else "$it fps" }, { if (it == 0) "Every picture the screen shows, no matter how fast a game runs" else if (it > 60) "Needs a screen and an encoder this fast" else null }) { v -> change { it.copy(fps = v) } }
                Choice("Quality", s.quality, Quality.entries, { it.label }) { v -> change { it.copy(quality = v, bitrate = 0) } }
                Choice("Bitrate", s.bitrate, listOf(0, 4, 8, 12, 16, 24, 32, 50, 80), { if (it == 0) "Automatic, from the quality" else "$it Mbit/s" }) { v -> change { it.copy(bitrate = v) } }
            }
            Choice("Format", s.codec, Codec.entries, { it.label }, { if (it == Codec.H264) "Plays everywhere" else "Smaller files, but some older devices can't play it" }) { v -> change { it.copy(codec = v) } }
            Choice("Direction", s.direction, Direction.entries, { it.label }, { if (it == Direction.AUTO) "The way you hold the phone when the recording starts" else null }) { v -> change { it.copy(direction = v) } }
            Text(effective, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Section("Sound") {
            Toggle("Record phone sound", s.sound, "What games, videos and music play. The microphone is never used. Apps can block this, and calls are not recorded.") { v -> change { it.copy(sound = v) } }
            if (s.sound) {
                Slide("Volume in the video", s.volume, 20..200, 10, { "$it %" }) { v -> change { it.copy(volume = v) } }
                if (!s.max) {
                    Toggle("Stereo", s.stereo) { v -> change { it.copy(stereo = v) } }
                    Choice("Sound quality", s.soundBitrate, listOf(96, 128, 192, 256, 320), { "$it kbit/s" }) { v -> change { it.copy(soundBitrate = v) } }
                }
            }
        }
        Section("Floating ball") {
            Toggle("Show the ball", s.ball, "Floats over other apps to start a recording") { setBall(it) }
            Choice("While recording", s.ballWhileRecording, BallWhileRecording.entries, { it.label }, { it.hint }) { v -> change { it.copy(ballWhileRecording = v) } }
            Box(Modifier.fillMaxWidth().height(112.dp), Alignment.Center) { Orb(s.ballColor, s.ballSize.dp, s.ballOpacity) }
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, maxItemsInEachRow = 8) {
                ballColors.forEach { (value, name) ->
                    val color = value.toInt()
                    val on = color == s.ballColor
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).selectable(on, role = Role.RadioButton) { change { it.copy(ballColor = color) } }
                            .semantics { contentDescription = name }.border(2.dp, if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                            .padding(6.dp).background(Color(color), CircleShape),
                    )
                }
            }
            Slide("Size", s.ballSize, 36..96, 4, { "$it dp" }) { v -> change { it.copy(ballSize = v) } }
            Slide("Opacity", s.ballOpacity, 20..100, 5, { "$it %" }) { v -> change { it.copy(ballOpacity = v) } }
            Toggle("Snap to the edge", s.ballSnaps) { v -> change { it.copy(ballSnaps = v) } }
            Choice("Tap", s.ballTap, BallAction.entries, { it.label }) { v -> change { it.copy(ballTap = v) } }
            Choice("Hold", s.ballHold, BallAction.entries, { it.label }) { v -> change { it.copy(ballHold = v) } }
            Toggle("Bring back after a restart", s.ballAfterRestart) { v -> change { it.copy(ballAfterRestart = v) } }
        }
        Section("Start and stop") {
            Choice("Countdown", s.countdown, listOf(0, 3, 5, 10), { if (it == 0) "None" else "$it seconds" }) { v -> change { it.copy(countdown = v) } }
            Toggle("Shake to stop", s.shakeToStop) { v -> change { it.copy(shakeToStop = v) } }
            if (s.shakeToStop) Choice("How hard to shake", s.shakeForce, listOf(1, 2, 3), { listOf("Lightly", "Normally", "Hard")[it - 1] }) { v -> change { it.copy(shakeForce = v) } }
            Toggle("Stop when the screen turns off", s.stopWithScreen, "Newer Android versions always do this when the phone locks") { v -> change { it.copy(stopWithScreen = v) } }
            Toggle("Keep the screen on", s.keepScreenOn, "Needs the permission to show the ball") { v -> change { it.copy(keepScreenOn = v) } }
            Toggle("Vibrate at start and stop", s.vibrate) { v -> change { it.copy(vibrate = v) } }
            Choice("Longest recording", s.maxMinutes, listOf(0, 1, 5, 10, 15, 30, 60, 120), { if (it == 0) "No limit" else if (it == 1) "1 minute" else "$it minutes" }) { v -> change { it.copy(maxMinutes = v) } }
            Choice("Largest file", s.maxMegabytes, listOf(0, 100, 500, 1000, 2000, 4000), { if (it == 0) "No limit" else if (it < 1000) "$it MB" else "${it / 1000} GB" }) { v -> change { it.copy(maxMegabytes = v) } }
        }
        Section("Files and app") {
            var prefix by remember { mutableStateOf(s.filePrefix) }
            OutlinedTextField(
                prefix, { new -> prefix = new.take(40); change { it.copy(filePrefix = prefix) } },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), label = { Text("File name starts with") }, singleLine = true,
                supportingText = { Text("Saved in Movies/OrbRec, with date and time") },
            )
            Toggle("Play when finished", s.openAfter) { v -> change { it.copy(openAfter = v) } }
            Choice("Appearance", s.look, Look.entries, { it.label }) { v -> change { it.copy(look = v) } }
            Tap("Reset all settings", "Your recordings stay") { change { Settings(ball = it.ball) }; prefix = Settings().filePrefix }
        }
    }
}
