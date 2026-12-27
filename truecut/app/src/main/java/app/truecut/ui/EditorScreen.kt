package app.truecut.ui

import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.truecut.Edge
import app.truecut.EditorModel
import app.truecut.Preview
import app.truecut.R
import app.truecut.Settings
import app.truecut.clock
import app.truecut.edit.Anim
import app.truecut.edit.Bars
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.ExportPlan
import app.truecut.edit.Filter
import app.truecut.edit.Frame
import app.truecut.edit.LETTERS
import app.truecut.edit.Lettering
import app.truecut.edit.Look
import app.truecut.edit.Mask
import app.truecut.edit.Motion
import app.truecut.edit.Music
import app.truecut.edit.OVERLAYS
import app.truecut.edit.Overlay
import app.truecut.edit.Project
import app.truecut.edit.Tone
import app.truecut.edit.Transition
import app.truecut.edit.canvas
import app.truecut.edit.clampCaption
import app.truecut.edit.fills
import app.truecut.edit.fpsLabel
import app.truecut.edit.shownSize
import app.truecut.media.Fonts
import app.truecut.media.Probe
import app.truecut.seconds
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Panel { SPEED, VOLUME, COLORS, FRAME, FILTER, TRANSITION, MOTION, LENGTH, STICKERS, FADE, SHAPE, ANIMATION, OPACITY }

interface EditorActions {
    fun pickVideos()
    fun pickMusic()
    fun pickOverlay()
    /** Asks for the microphone when that wasn't done yet. */
    fun record()
    fun replace(uri: String)
    fun export()
    fun crop()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(m: EditorModel, s: Settings, preview: Preview, act: EditorActions) {
    val p = m.project ?: return
    val plan = m.plan(s)
    // Only while a text is edited, because phones sometimes report a keyboard that isn't there.
    val typing = WindowInsets.isImeVisible && m.caption != null
    // What a tap on the timeline opens together with the clip that it selects.
    var opening by remember { mutableStateOf<Panel?>(null) }
    var panel by remember(m.selected) { mutableStateOf(opening).also { opening = null } }
    val snackbar = remember { SnackbarHostState() }
    // The preview stays the same one, only everything around it goes away. That way the player goes on without a break.
    var enlarged by rememberSaveable { mutableStateOf(false) }
    val big = enlarged && plan != null && p.clips.isNotEmpty()
    LaunchedEffect(m.note) {
        val n = m.note ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(n.text, n.action, duration = SnackbarDuration.Long)
        if (m.note === n) m.note = null
        if (r == SnackbarResult.ActionPerformed) n.run()
    }
    LaunchedEffect(p, plan == null) { if (plan != null) { preview.show(p); if (!preview.playing) preview.seek(m.time) } }
    var played by remember { mutableStateOf(false) }
    LaunchedEffect(preview.playing) {
        if (preview.playing) {
            played = true
            while (true) { withFrameMillis { }; m.time = preview.now(); preview.tick(m.time) }
        } else if (played) {
            // The last picture came after the last look at the clock.
            played = false
            m.time = preview.now()
            m.stopVoice()
        }
    }
    LaunchedEffect(m.recording != null) {
        preview.silent = m.recording != null
        if (m.recording != null) preview.play() else preview.pause()
    }

    fun seek(t: Long) { preview.pause(); m.time = t; preview.seek(t) }
    /** Plays from here, so that a chosen animation is seen. */
    fun show(t: Long) { seek(max(0, t)); preview.play() }

    Scaffold(
        // The bars at the top and bottom leave room for the system themselves.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            if (!big) Row(Modifier.statusBarsPadding().fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ preview.pause(); m.close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to projects") }
                IconButton(m::undo, enabled = m.canUndo) { Icon(painterResource(R.drawable.ic_undo), "Undo") }
                IconButton(m::redo, enabled = m.canRedo) { Icon(painterResource(R.drawable.ic_redo), "Redo") }
                Spacer(Modifier.weight(1f))
                if (plan != null) Badge(plan) { preview.pause(); act.export() }
                Button({ preview.pause(); act.export() }, Modifier.padding(horizontal = 8.dp), enabled = plan != null) { Text("Export") }
            }
        },
    ) { room ->
        Column(Modifier.padding(room).fillMaxSize()) {
            if (m.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth().then(if (big) Modifier.background(Color.Black) else Modifier.padding(8.dp)), contentAlignment = Alignment.Center) {
                val lost = p.files.firstOrNull { it in m.missing }
                if (lost != null) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 340.dp)) {
                    Text("A file of this project can't be opened any more: ${Probe.name(LocalContext.current, Uri.parse(lost))}. Choose it again to go on.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button({ act.replace(lost) }, Modifier.padding(top = 12.dp)) { Text("Choose the file") }
                } else if (p.clips.isEmpty()) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Button(act::pickVideos) { Text("Add videos or pictures") }
                    TextButton(m::addBlack) { Text("Add a black clip") }
                }
                else if (plan != null) {
                    PreviewBox(p, canvas(p, Probe::facts), m.time, preview.playing, m.selected, object : PreviewActions {
                        override fun attach(view: TextureView) = preview.attach(view)
                        override fun overlay(id: Long, view: TextureView?) = preview.overlay(id, view)
                        override fun select(id: Long?) { m.settle(); m.selected = id }
                        override fun place(id: Long, x: Float, y: Float) = m.change("move$id") { it.editCaption(id) { c -> c.copy(x = x, y = y) }.editOverlay(id) { o -> o.copy(x = x, y = y) } }
                        override fun resize(id: Long, by: Float) = m.change("size$id") { it.editCaption(id) { c -> c.copy(size = (c.size * by).coerceIn(LETTERS)) }.editOverlay(id) { o -> o.copy(size = (o.size * by).coerceIn(OVERLAYS)) } }
                        // Together with the size, because one movement does both.
                        override fun turn(id: Long, to: Float) = m.change("size$id") { it.editCaption(id) { c -> c.copy(angle = to) }.editOverlay(id) { o -> o.copy(angle = to) } }
                        override fun moved() = m.settle()
                    }, Modifier.fillMaxSize())
                    preview.error?.let { Text(it, Modifier.background(Color(0xcc000000), RoundedCornerShape(8.dp)).padding(12.dp)) }
                    if (big) BigPreview(m.time, p.length, canvas(p, Probe::facts).let { (w, h) -> w > h }, preview, ::seek) { enlarged = false }
                }
                // Here it covers neither the timeline nor the tools.
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            if (!big) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${clock(m.time)} / ${clock(p.length)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton({ if (preview.playing) preview.pause() else preview.play() }, enabled = plan != null) {
                    if (preview.playing) Icon(painterResource(R.drawable.ic_pause), "Pause") else Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(32.dp))
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                    IconButton({ m.settle(); m.selected = null; enlarged = true; preview.play() }, enabled = plan != null && p.clips.isNotEmpty() && m.recording == null) { Icon(painterResource(R.drawable.ic_fullscreen), "Full screen") }
                    Box {
                        var adding by remember { mutableStateOf(false) }
                        TextButton({ adding = true }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text("Clip") }
                        DropdownMenu(adding, { adding = false }) {
                            DropdownMenuItem({ Text("Videos or pictures") }, { adding = false; act.pickVideos() })
                            DropdownMenuItem({ Text("Black clip") }, { adding = false; preview.pause(); m.addBlack() })
                        }
                    }
                }
            }
            if (!typing && !big) Timeline(
                p, m.time, m.selected, { Probe.facts(it)?.video }, { Probe.facts(it)?.length ?: 0 }, plan?.exact == true || plan?.pictureReasons?.all { "copy points" in it } == true,
                object : TimelineActions {
                    override fun scrub(time: Long) = seek(time)
                    override fun scrubbing(on: Boolean) = preview.scrubbing(on)
                    override fun select(id: Long?) { m.settle(); m.selected = id }
                    override fun peek(id: Long, sourceTime: Long) { preview.pause(); preview.peek(p.clips.indexOfFirst { it.id == id }, sourceTime) }
                    override fun trim(id: Long, edge: Edge, to: Long) {
                        m.trim(id, edge, to)
                        // A changed project is shown anyway.
                        if (m.project === p) preview.seek(m.time)
                    }
                    override fun times(id: Long, start: Long, end: Long, moved: Boolean) = when {
                        p.overlays.any { it.id == id } -> m.overlayTimes(id, start, end, moved)
                        p.sounds.any { it.id == id } -> m.soundTimes(id, start, end, moved)
                        else -> m.change { it.editCaption(id) { c -> clampCaption(c.copy(start = start, end = end), p.length) } }
                    }
                    override fun transition(id: Long) {
                        m.settle()
                        if (m.selected == id) panel = Panel.TRANSITION else { opening = Panel.TRANSITION; m.selected = id }
                    }
                },
                Modifier.height(timelineHeight(p)),
            )
            if (!big) Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.navigationBarsPadding().imePadding().padding(vertical = 8.dp)) {
                    val clip = m.clip
                    val caption = m.caption
                    val sound = m.sound
                    val overlay = m.overlay
                    fun toggle(to: Panel) { m.settle(); panel = if (panel == to) null else to }
                    @Composable fun Open(to: Panel, name: String, icon: Int) = Tool(name, painterResource(icon), panel == to) { toggle(to) }
                    val bin = rememberVectorPainter(Icons.Filled.Delete)
                    if (panel == Panel.FRAME && (clip != null || m.selected == null)) FramePanel(p, m)
                    when {
                        clip != null -> {
                            val still = Probe.facts(clip.uri)?.video?.still == true
                            fun set(key: String?, change: (Clip) -> Clip) = m.change(key?.let { it + clip.id }) { it.edit(clip.id, change) }
                            when (panel) {
                                Panel.SPEED -> SpeedPanel(clip, m, plan)
                                Panel.VOLUME -> Column {
                                    Percent("Volume", clip.volume, m::settle) { v -> set("volume") { it.copy(volume = v) } }
                                    FadeSlides(clip.fadeIn, clip.fadeOut, clip.length, m::settle, { v -> set("fadeIn") { it.copy(fadeIn = v) } }, { v -> set("fadeOut") { it.copy(fadeOut = v) } })
                                }
                                Panel.COLORS -> ColorPanel(clip, m)
                                Panel.FILTER -> Column {
                                    Chips(Filter.entries, clip.filter, { it.label }) { f -> set(null) { it.copy(filter = f) } }
                                    if (clip.filter != Filter.NONE) Percent("Strength of the filter", clip.strength, m::settle) { v -> set("strength") { it.copy(strength = v) } }
                                }
                                Panel.TRANSITION -> Column {
                                    if (p.clips.first() == clip) Hint("This is the first clip. Transitions are between two clips.")
                                    else {
                                        // Starting a little earlier shows what was chosen.
                                        Chips(Transition.entries, clip.enter, { it.label }) { e -> set(null) { it.copy(enter = e) }; seek(max(0, p.startOf(p.clips.indexOf(clip)) - 500_000)); if (e != Transition.NONE) preview.play() }
                                        if (clip.enter != Transition.NONE) Slide("Length", clip.enterTime / 1e6f, .2f..3f, seconds(clip.enterTime), m::settle) { v -> set("enterTime") { it.copy(enterTime = (v * 10).roundToInt() * 100_000L) } }
                                    }
                                }
                                Panel.MOTION -> Chips(Motion.entries, clip.motion, { it.label }) { v -> set(null) { it.copy(motion = v) } }
                                Panel.LENGTH -> LengthPanel(clip, m)
                                else -> {}
                            }
                            Tools {
                                if (still) Open(Panel.LENGTH, "Duration", R.drawable.ic_time)
                                Tool("Split", painterResource(R.drawable.ic_cut)) { preview.pause(); m.split() }
                                Tool("Delete", bin) { m.change { it.remove(clip.id) } }
                                if (!still) Tool("Freeze", painterResource(R.drawable.ic_freeze)) { preview.pause(); m.freeze() }
                                if (!still) Open(Panel.SPEED, "Speed", R.drawable.ic_speed)
                                if (!still) Open(Panel.VOLUME, "Volume", R.drawable.ic_volume)
                                Open(Panel.TRANSITION, "Transition", R.drawable.ic_transition)
                                // None of this can be seen on plain black.
                                if (!clip.blank) {
                                    Open(Panel.FILTER, "Filters", R.drawable.ic_filter)
                                    Open(Panel.COLORS, "Colours", R.drawable.ic_colors)
                                    Tool("Crop, turn", painterResource(R.drawable.ic_crop)) { preview.pause(); act.crop() }
                                    Open(Panel.MOTION, "Movement", R.drawable.ic_motion)
                                }
                                Open(Panel.FRAME, "Aspect ratio", R.drawable.ic_frame)
                                Tool("Copy", painterResource(R.drawable.ic_copy)) { m.duplicate(clip.id) }
                                Tool("Earlier", rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardArrowLeft), enabled = p.clips.first() != clip) { m.change { it.move(clip.id, -1) }; seek(m.project!!.startOf(m.project!!.clips.indexOfFirst { it.id == clip.id })) }
                                Tool("Later", rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardArrowRight), enabled = p.clips.last() != clip) { m.change { it.move(clip.id, 1) }; seek(m.project!!.startOf(m.project!!.clips.indexOfFirst { it.id == clip.id })) }
                            }
                        }
                        caption != null -> CaptionPanel(caption, m, typing, ::show)
                        overlay != null -> {
                            fun set(key: String?, change: (Overlay) -> Overlay) = m.change(key?.let { it + overlay.id }) { it.editOverlay(overlay.id, change) }
                            when (panel) {
                                Panel.OPACITY -> Percent("Opacity", overlay.opacity, m::settle) { v -> set("opacity") { it.copy(opacity = v.coerceAtLeast(.05f)) } }
                                Panel.SHAPE -> Chips(Mask.entries, overlay.mask, { it.label }) { v -> set(null) { it.copy(mask = v) } }
                                Panel.VOLUME -> Percent("Volume", overlay.volume, m::settle) { v -> set("volume") { it.copy(volume = v) } }
                                Panel.ANIMATION -> Animations(Anim.entries.filter { !it.forTexts }, overlay.enter, overlay.leave, { v -> set(null) { it.copy(enter = v) }; show(overlay.start) }, { v -> set(null) { it.copy(leave = v) }; show(overlay.end - 1_200_000) })
                                else -> {}
                            }
                            Tools {
                                Tool("Done", rememberVectorPainter(Icons.Filled.Check)) { m.settle(); m.selected = null }
                                Tool("Delete", bin) { m.change { it.remove(overlay.id) } }
                                Open(Panel.ANIMATION, "Animation", R.drawable.ic_motion)
                                Open(Panel.OPACITY, "Opacity", R.drawable.ic_fade)
                                Open(Panel.SHAPE, "Shape", R.drawable.ic_shape)
                                Tool("Crop, turn", painterResource(R.drawable.ic_crop)) { preview.pause(); act.crop() }
                                if (Probe.facts(overlay.uri)?.sound != null) Open(Panel.VOLUME, "Volume", R.drawable.ic_volume)
                                Tool("Fill", painterResource(R.drawable.ic_frame)) { m.change { fillWith(it, overlay) } }
                                Tool("Copy", painterResource(R.drawable.ic_copy)) { m.duplicate(overlay.id) }
                                Tool("To the front", painterResource(R.drawable.ic_layer_up), enabled = p.overlays.last() != overlay) { m.change { it.raise(overlay.id, true) } }
                                Tool("To the back", painterResource(R.drawable.ic_layer_down), enabled = p.overlays.first() != overlay) { m.change { it.raise(overlay.id, false) } }
                            }
                        }
                        sound != null -> SoundPanel(sound, p, m)
                        else -> {
                            if (panel == Panel.STICKERS) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                                STICKERS.forEach { e -> Text(e, Modifier.clip(CircleShape).clickable { preview.pause(); m.addCaption(e) }.padding(8.dp), fontSize = 30.sp) }
                            }
                            if (m.recording != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Recording your voice, ${seconds(m.time - m.recording!!)}", Modifier.weight(1f))
                                Button(m::stopVoice) { Icon(painterResource(R.drawable.ic_stop), null, Modifier.size(18.dp)); Text("Stop") }
                            } else Tools {
                                Tool("Split", painterResource(R.drawable.ic_cut), enabled = plan != null) { preview.pause(); m.split() }
                                Tool("Text", painterResource(R.drawable.ic_text), enabled = plan != null) { preview.pause(); m.addCaption() }
                                Tool("Overlay", painterResource(R.drawable.ic_overlay), enabled = plan != null) { preview.pause(); act.pickOverlay() }
                                Tool("Freeze", painterResource(R.drawable.ic_freeze), enabled = plan != null) { preview.pause(); m.freeze() }
                                Tool("Stickers", painterResource(R.drawable.ic_sticker), panel == Panel.STICKERS, enabled = plan != null) { toggle(Panel.STICKERS) }
                                Tool("Music", painterResource(R.drawable.ic_music), enabled = plan != null) { act.pickMusic() }
                                Tool("Voice", painterResource(R.drawable.ic_mic), enabled = plan != null) { preview.pause(); act.record() }
                                Tool("Aspect ratio", painterResource(R.drawable.ic_frame), panel == Panel.FRAME, enabled = plan != null) { toggle(Panel.FRAME) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val STICKERS = ("😀 😂 😍 😎 🥳 😱 😭 😡 🤔 🤯 😴 👀 👍 👎 👏 🙏 💪 👉 👈 👆 👇 ✌️ ❤️ 💔 💯 🔥 ✨ ⭐ ⚡ 💥 🎉 🎁 🏆 🥇 👑 💰 🎵 🎮 ⚽ 🏀 🚀 ✈️ 🚗 " +
    "🏠 🌍 🌈 ☀️ ❄️ 🌊 🌸 🌲 🐶 🐱 🦊 🐼 🦄 🍕 🍔 🍦 ☕ 🎂 ✅ ❌ ❗ ❓ ➡️ ⬅️ ⬆️ ⬇️ 🔴 🟢 🔵 💬 📍 📷 🎬").split(" ")

/** Makes an overlay so large that it covers the whole picture. */
private fun fillWith(p: Project, o: Overlay): Project {
    val v = Probe.facts(o.uri)?.video ?: return p
    val (w, h) = canvas(p, Probe::facts)
    val (sw, sh) = shownSize(o, v)
    return p.editOverlay(o.id) { it.copy(x = .5f, y = .5f, angle = 0f, size = max(1f, h * sw / (sh * w.toFloat())).coerceIn(OVERLAYS)) }
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun <T> Chips(all: List<T>, chosen: T, label: (T) -> String, choose: (T) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    all.forEach { v -> FilterChip(v == chosen, { choose(v) }, { Text(label(v)) }) }
}

/** From 0 to 100 %, in steps of 5. */
@Composable
private fun Percent(title: String, value: Float, done: () -> Unit, change: (Float) -> Unit) = Slide(title, value, 0f..1f, "${(value * 100).roundToInt()} %", done) { change((it * 20).roundToInt() / 20f) }

@Composable
private fun FadeSlides(fadeIn: Long, fadeOut: Long, length: Long, done: () -> Unit, setIn: (Long) -> Unit, setOut: (Long) -> Unit) {
    val most = min(10f, length / 1e6f).coerceAtLeast(.1f)
    fun step(v: Float) = (v * 10).roundToInt() * 100_000L
    Slide("Fade in", (fadeIn / 1e6f).coerceIn(0f, most), 0f..most, seconds(fadeIn), done) { setIn(step(it)) }
    Slide("Fade out", (fadeOut / 1e6f).coerceIn(0f, most), 0f..most, seconds(fadeOut), done) { setOut(step(it)) }
}

@Composable
private fun Animations(all: List<Anim>, enter: Anim, leave: Anim, setEnter: (Anim) -> Unit, setLeave: (Anim) -> Unit) = Column {
    Hint("Appear")
    Chips(all, enter, { it.label }, setEnter)
    Hint("Disappear")
    Chips(all.filter { it != Anim.TYPE }, leave, { it.label }, setLeave)
}

/** How long a picture or a frozen moment is shown. */
@Composable
private fun LengthPanel(clip: Clip, m: EditorModel) = Column {
    val length = clip.end - clip.start
    // Even steps feel even for short and long times.
    Slide("Shown for", ln(length / 1e6f).coerceIn(ln(.1f), ln(600f)), ln(.1f)..ln(600f), seconds(length), m::settle) { v ->
        val s = exp(v)
        m.show(clip.id, if (s < 10) (s * 10).roundToInt() * 100_000L else s.roundToInt() * 1_000_000L)
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip({ m.settle(); m.show(clip.id, length - 100_000) }, { Text("−0.1 s") })
        AssistChip({ m.settle(); m.show(clip.id, length + 100_000) }, { Text("+0.1 s") })
        listOf(1, 2, 3, 5, 10, 30, 60).forEach { s -> FilterChip(length == s * 1_000_000L, { m.settle(); m.show(clip.id, s * 1_000_000L) }, { Text("$s s") }) }
    }
}

/** Always says whether the picture stays as it is. */
@Composable
private fun Badge(plan: ExportPlan, open: () -> Unit) {
    val color = if (plan.exact) Exact else Encoded
    Surface(onClick = open, color = color.copy(alpha = .16f), shape = CircleShape) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(color, CircleShape))
            Text(if (plan.exact) "Exact copy" else "Re-encodes", Modifier.padding(start = 6.dp), color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun Tools(content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) { content() }

@Composable
private fun Tool(name: String, icon: Painter, on: Boolean = false, enabled: Boolean = true, action: () -> Unit) {
    val color = when { !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = .35f); on -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurface }
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled, role = Role.Button, onClick = action).widthIn(min = 68.dp).padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), color)
        Text(name, Modifier.padding(top = 4.dp), color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun SpeedPanel(clip: Clip, m: EditorModel, plan: ExportPlan?) {
    val fps = Probe.facts(clip.uri)?.video?.fps ?: 0f
    Column {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f, 8f).forEach { v ->
                FilterChip(clip.speed == v, { m.change { it.edit(clip.id) { c -> c.copy(speed = v) } }; val now = m.project!!; m.time = now.startOf(now.clips.indexOfFirst { it.id == clip.id }) }, { Text(speedLabel(v)) })
            }
        }
        val hint = when {
            clip.speed < 1 -> "Slowed down, ${fpsLabel(fps)} fps become ${fpsLabel(fps * clip.speed)} fps. No pictures are made up."
            clip.speed > 1 -> "The video stays at ${fpsLabel(plan?.fps ?: fps)} fps."
            else -> null
        }
        if (hint != null) Text(hint, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ColorPanel(clip: Clip, m: EditorModel) {
    val t = clip.tone
    fun set(new: Tone) = m.change("tone${clip.id}") { it.edit(clip.id) { c -> c.copy(tone = new) } }
    // Steps, and the middle is easy to hit again.
    fun step(v: Float) = (v * 50).roundToInt() / 50f
    fun label(v: Float) = (v * 100).roundToInt().let { if (it > 0) "+$it" else "$it" }
    Column {
        Slide("Brightness", t.brightness, -1f..1f, label(t.brightness), m::settle) { set(t.copy(brightness = step(it))) }
        Slide("Contrast", t.contrast, -1f..1f, label(t.contrast), m::settle) { set(t.copy(contrast = step(it))) }
        Slide("Saturation", t.saturation, -1f..1f, label(t.saturation), m::settle) { set(t.copy(saturation = step(it))) }
        Slide("Warmth", t.warmth, -1f..1f, label(t.warmth), m::settle) { set(t.copy(warmth = step(it))) }
        Percent("Dark corners", clip.vignette, m::settle) { v -> m.change("vignette${clip.id}") { it.edit(clip.id) { c -> c.copy(vignette = v) } } }
        if (!t.isNeutral || clip.vignette > 0f) TextButton({ m.settle(); m.change { it.edit(clip.id) { c -> c.copy(tone = Tone(), vignette = 0f) } } }, Modifier.padding(horizontal = 8.dp)) { Text("Reset colours") }
    }
}

private val FRAMES = listOf(16 to 9, 9 to 16, 1 to 1, 4 to 5, 4 to 3, 3 to 4, 21 to 9)

/** The shape of the finished picture. */
@Composable
private fun FramePanel(p: Project, m: EditorModel) {
    fun set(f: Frame?) { m.settle(); m.change { it.copy(frame = f) } }
    val f = p.frame
    val hint = MaterialTheme.typography.bodySmall
    Column {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(f == null, { set(null) }, { Text("Original") })
            FRAMES.forEach { (w, h) ->
                val new = Frame(w, h, f?.fill == true)
                FilterChip(f == new, { set(new) }, { Text(new.label) })
            }
        }
        if (f != null) Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!f.fill, { set(f.copy(fill = false)) }, { Text("Whole picture") })
            FilterChip(f.fill, { set(f.copy(fill = true)) }, { Text("Fill, cut off edges") })
        }
        val (w, h) = canvas(p, Probe::facts)
        val beside = p.clips.any { c -> !p.fills(c) && Probe.facts(c.uri)?.video?.let { v -> shownSize(c, v).let { (cw, ch) -> abs(cw * h - ch * w) > 2 * max(w, h) } } == true }
        if (beside) { Hint("Next to the clips"); Chips(Bars.entries, p.bars, { it.label }) { v -> m.settle(); m.change { it.copy(bars = v) } } }
        Text("Video size: $w × $h", Modifier.padding(horizontal = 16.dp), style = hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CaptionPanel(c: Caption, m: EditorModel, typing: Boolean, show: (Long) -> Unit) {
    val focus = LocalFocusManager.current
    fun set(key: String?, change: (Caption) -> Caption) = m.change(key?.let { it + c.id }) { it.editCaption(c.id, change) }
    Column {
        OutlinedTextField(c.text, { v -> set("text") { it.copy(text = v) } }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text("Text") }, maxLines = 2)
        // The keyboard needs the room. Everything else comes back when it closes.
        if (typing) {
            TextButton({ focus.clearFocus() }, Modifier.align(Alignment.End).padding(horizontal = 8.dp)) { Text("Font and size") }
            return@Column
        }
        var mixing by remember(c.id) { mutableStateOf(false) }
        var moving by remember(c.id) { mutableStateOf(false) }
        if (moving) {
            Animations(Anim.entries, c.enter, c.leave, { v -> set(null) { it.copy(enter = v) }; show(c.start) }, { v -> set(null) { it.copy(leave = v) }; show(c.end - 1_200_000) })
            Percent("Opacity", c.opacity, m::settle) { v -> set("opacity") { it.copy(opacity = v.coerceAtLeast(.05f)) } }
        } else if (mixing) ColorMixer(c.color, m::settle) { v -> set("color") { it.copy(color = v) } }
        else {
            FontPicker(c) { l -> set(null) { it.copy(font = l) } }
            // Even steps on the slider feel even when the letters grow by factors.
            val low = ln(LETTERS.start)
            val high = ln(LETTERS.endInclusive)
            Slide("Text size", ln(c.size), low..high, "${(c.size * 100).roundToInt()}", m::settle) { v -> set("size") { it.copy(size = exp(v).coerceIn(LETTERS)) } }
        }
        if (!moving) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Swatch("Mix your own colour", Brush.sweepGradient(RAINBOW), mixing) { m.settle(); mixing = !mixing }
            TEXT_COLORS.forEach { (name, argb) ->
                val color = Color(argb)
                Swatch(name, SolidColor(color), !mixing && c.color == color.toArgb()) { m.settle(); mixing = false; set(null) { it.copy(color = color.toArgb()) } }
            }
        }
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(moving, { m.settle(); moving = !moving }, { Text("Animation") })
                FilterChip(c.bold && c.font.hasBold, { set(null) { it.copy(bold = !it.bold) } }, { Text("Bold", fontWeight = FontWeight.Bold) }, enabled = c.font.hasBold)
                FilterChip(c.italic, { set(null) { it.copy(italic = !it.italic) } }, { Text("Italic", fontStyle = FontStyle.Italic) })
                FilterChip(c.box, { set(null) { it.copy(box = !it.box) } }, { Text("Background") })
                FilterChip(c.outline, { set(null) { it.copy(outline = !it.outline) } }, { Text("Outline") })
            }
            IconButton({ m.duplicate(c.id) }) { Icon(painterResource(R.drawable.ic_copy), "Copy text") }
            IconButton({ m.change { it.remove(c.id) } }) { Icon(Icons.Filled.Delete, "Delete text") }
            TextButton({ m.settle(); m.selected = null }) { Text("Done") }
        }
    }
}

/** The fonts in groups. Each name is written in its own font. */
@Composable
private fun FontPicker(c: Caption, pick: (Lettering) -> Unit) {
    val fonts = Fonts.get(LocalContext.current)
    var look by remember(c.id) { mutableStateOf(c.font.look) }
    Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        Look.entries.forEach { l ->
            val on = l == look
            Text(
                l.label, Modifier.clip(CircleShape).selectable(on, role = Role.Tab) { look = l }.padding(horizontal = 10.dp, vertical = 8.dp),
                if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1,
            )
        }
    }
    val group = Lettering.entries.filter { it.look == look }
    // A new list for each group, which starts at the chosen font.
    val list = remember(look) { LazyListState(group.indexOf(c.font).coerceAtLeast(0)) }
    LazyRow(state = list, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(group, { it.name }) { l ->
            FilterChip(c.font == l, { pick(l) }, { Text(l.label, fontFamily = FontFamily(fonts.of(l, c.bold)), style = MaterialTheme.typography.titleMedium, maxLines = 1) })
        }
    }
}

private val TEXT_COLORS = listOf(
    "White" to 0xffffffff, "Black" to 0xff000000, "Light grey" to 0xffc9ced6, "Grey" to 0xff7b8494,
    "Yellow" to 0xffffe14d, "Gold" to 0xffffb800, "Orange" to 0xffff8a1f, "Coral" to 0xffff6f61, "Red" to 0xffff4d5e, "Dark red" to 0xffb3001b,
    "Pink" to 0xffff4fa3, "Light pink" to 0xffffb3d1, "Magenta" to 0xffe833ff, "Purple" to 0xff9b5cff, "Lavender" to 0xffcdb8ff,
    "Dark blue" to 0xff1f3bb3, "Blue" to 0xff4aa8ff, "Light blue" to 0xffa8dcff, "Cyan" to 0xff1fe5ff, "Turquoise" to 0xff17c3b2,
    "Mint" to 0xffa8f5d0, "Green" to 0xff3ddc84, "Neon green" to 0xffa6ff00, "Dark green" to 0xff14713d, "Beige" to 0xfff3dfc1, "Brown" to 0xff8a5a33,
)

private val RAINBOW = (0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) }

@Composable
private fun Swatch(name: String, fill: Brush, on: Boolean, action: () -> Unit) = Box(
    Modifier.size(36.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
        .selectable(on, role = Role.RadioButton, onClick = action).semantics { contentDescription = name }.padding(if (on) 4.dp else 1.dp).background(fill, CircleShape),
)

/** Hue, strength and brightness. */
@Composable
private fun ColorMixer(color: Int, done: () -> Unit, change: (Int) -> Unit) {
    // Kept here, because white, grey and black don't say which hue the slider was on.
    var hsv by remember { mutableStateOf(FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) }) }
    // Undo and redo change the colour from outside.
    val now = if (android.graphics.Color.HSVToColor(hsv) == color) hsv else FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) }
    fun set(h: Float, s: Float, v: Float) { hsv = floatArrayOf(h, s, v); change(android.graphics.Color.HSVToColor(hsv)) }
    val (h, s, v) = now
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        // On white, grey or black a new hue would change nothing to see, so it starts strong.
        ColorSlide("Colour", h, 0f..360f, RAINBOW, done) { if (s < .05f || v < .05f) set(it, 1f, 1f) else set(it, s, v) }
        ColorSlide("Strength", s, 0f..1f, listOf(Color.hsv(h, 0f, v), Color.hsv(h, 1f, v)), done) { set(h, it, v) }
        ColorSlide("Lightness", v, 0f..1f, listOf(Color.Black, Color.hsv(h, s, 1f)), done) { set(h, s, it) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorSlide(title: String, value: Float, range: ClosedFloatingPointRange<Float>, colors: List<Color>, done: () -> Unit, change: (Float) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(84.dp), style = MaterialTheme.typography.bodyMedium)
        Slider(
            value, change, Modifier.weight(1f).height(44.dp).semantics { contentDescription = title }, valueRange = range, onValueChangeFinished = done,
            colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.onSurface),
            track = { Box(Modifier.fillMaxWidth().height(14.dp).background(Brush.horizontalGradient(colors), CircleShape)) },
        )
    }

@Composable
private fun SoundPanel(s: Music, p: Project, m: EditorModel) {
    fun set(key: String?, change: (Music) -> Music) = m.change(key?.let { it + s.id }) { it.editSound(s.id, change) }
    Column {
        Percent("Volume", s.volume, m::settle) { v -> set("volume") { it.copy(volume = v) } }
        FadeSlides(s.fadeIn, s.fadeOut, s.stops(p.length) - s.start, m::settle, { v -> set("fadeIn") { it.copy(fadeIn = v) } }, { v -> set("fadeOut") { it.copy(fadeOut = v) } })
        val latest = (s.length - 1_000_000).coerceAtLeast(0)
        if (latest > 0) Slide("Skip the beginning", s.from.toFloat(), 0f..latest.toFloat(), clock(s.from), m::settle) { v -> set("from") { it.copy(from = v.toLong() / 100_000 * 100_000) } }
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(s.loop, { set(null) { it.copy(loop = !it.loop) } }, { Text("Repeat") }, Modifier.padding(start = 8.dp))
            Spacer(Modifier.weight(1f))
            TextButton({ m.change { it.remove(s.id) } }) { Text("Remove") }
            TextButton({ m.settle(); m.selected = null }) { Text("Done") }
        }
    }
}
