package app.truecut.ui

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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.truecut.Edge
import app.truecut.EditorModel
import app.truecut.Preview
import app.truecut.R
import app.truecut.Settings
import app.truecut.clock
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.ExportPlan
import app.truecut.edit.Frame
import app.truecut.edit.LETTERS
import app.truecut.edit.Lettering
import app.truecut.edit.Look
import app.truecut.edit.Music
import app.truecut.edit.Project
import app.truecut.edit.Tone
import app.truecut.edit.canvas
import app.truecut.edit.clampCaption
import app.truecut.edit.fpsLabel
import app.truecut.media.Fonts
import app.truecut.media.Probe
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

private enum class Panel { SPEED, VOLUME, COLORS, FRAME }

interface EditorActions {
    fun pickVideos()
    fun pickMusic()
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
    var panel by remember(m.selected) { mutableStateOf<Panel?>(null) }
    val snackbar = remember { SnackbarHostState() }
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
            while (true) { withFrameMillis { }; m.time = preview.now() }
        } else if (played) {
            // The last picture came after the last look at the clock.
            played = false
            m.time = preview.now()
        }
    }

    fun seek(t: Long) { preview.pause(); m.time = t; preview.seek(t) }

    Scaffold(
        // The bars at the top and bottom leave room for the system themselves.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Row(Modifier.statusBarsPadding().fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
            Box(Modifier.weight(1f).fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                val lost = p.clips.firstOrNull { it.uri in m.missing }
                if (lost != null) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 340.dp)) {
                    Text("A video of this project can't be opened any more. Choose it again to go on.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button({ act.replace(lost.uri) }, Modifier.padding(top = 12.dp)) { Text("Choose the video") }
                } else if (p.clips.isEmpty()) Button(act::pickVideos) { Text("Add video") }
                else if (plan != null) {
                    val clip = p.at(m.time)?.let { p.clips[it.first] }
                    PreviewBox(
                        canvas(p, Probe::facts), p.frame?.fill == true, clip, clip?.let { Probe.facts(it.uri)?.video }, p.captions, m.time, m.selected, preview::attach, { m.selected = it },
                        { id, dx, dy -> m.change("move$id") { it.editCaption(id) { c -> c.copy(x = (c.x + dx).coerceIn(0f, 1f), y = (c.y + dy).coerceIn(0f, 1f)) } } },
                        { id, by -> m.change("size$id") { it.editCaption(id) { c -> c.copy(size = (c.size * by).coerceIn(LETTERS)) } } }, m::settle, Modifier.fillMaxSize(),
                    )
                    preview.error?.let { Text(it, Modifier.background(Color(0xcc000000), RoundedCornerShape(8.dp)).padding(12.dp)) }
                }
                // Here it covers neither the timeline nor the tools.
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${clock(m.time)} / ${clock(p.length)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton({ if (preview.playing) preview.pause() else preview.play() }, enabled = plan != null) {
                    if (preview.playing) Icon(painterResource(R.drawable.ic_pause), "Pause") else Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(32.dp))
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                    TextButton(act::pickVideos) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text("Video") }
                }
            }
            if (!typing) Timeline(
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
                    override fun captionTimes(id: Long, start: Long, end: Long) = m.change { it.editCaption(id) { c -> clampCaption(c.copy(start = start, end = end), p.length) } }
                },
                Modifier.height(if (p.music != null) 148.dp else if (p.captions.isNotEmpty()) 120.dp else 92.dp),
            )
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.navigationBarsPadding().imePadding().padding(vertical = 8.dp)) {
                    val clip = m.clip
                    val caption = m.caption
                    val music = p.music?.takeIf { m.selected == EditorModel.MUSIC }
                    fun toggle(to: Panel) { m.settle(); panel = if (panel == to) null else to }
                    if (panel == Panel.FRAME && caption == null && music == null) FramePanel(p, m)
                    when {
                        clip != null -> {
                            when (panel) {
                                Panel.SPEED -> SpeedPanel(clip, m, plan)
                                Panel.VOLUME -> Slide("Volume", clip.volume, 0f..1f, "${(clip.volume * 100).roundToInt()} %", m::settle) { v -> m.change("volume${clip.id}") { it.edit(clip.id) { c -> c.copy(volume = (v * 20).roundToInt() / 20f) } } }
                                Panel.COLORS -> ColorPanel(clip, m)
                                else -> {}
                            }
                            Tools {
                                Tool("Split", painterResource(R.drawable.ic_cut)) { preview.pause(); m.split() }
                                Tool("Delete", rememberVectorPainter(Icons.Filled.Delete)) { m.change { it.remove(clip.id) } }
                                Tool("Speed", painterResource(R.drawable.ic_speed), panel == Panel.SPEED) { toggle(Panel.SPEED) }
                                Tool("Volume", painterResource(R.drawable.ic_volume), panel == Panel.VOLUME) { toggle(Panel.VOLUME) }
                                Tool("Crop, turn", painterResource(R.drawable.ic_crop)) { preview.pause(); act.crop() }
                                Tool("Aspect ratio", painterResource(R.drawable.ic_frame), panel == Panel.FRAME) { toggle(Panel.FRAME) }
                                Tool("Colours", painterResource(R.drawable.ic_colors), panel == Panel.COLORS) { toggle(Panel.COLORS) }
                                Tool("Copy", painterResource(R.drawable.ic_copy)) { m.change { it.duplicate(clip.id) } }
                                Tool("Earlier", rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardArrowLeft), enabled = p.clips.first() != clip) { m.change { it.move(clip.id, -1) }; seek(m.project!!.startOf(m.project!!.clips.indexOfFirst { it.id == clip.id })) }
                                Tool("Later", rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardArrowRight), enabled = p.clips.last() != clip) { m.change { it.move(clip.id, 1) }; seek(m.project!!.startOf(m.project!!.clips.indexOfFirst { it.id == clip.id })) }
                            }
                        }
                        caption != null -> CaptionPanel(caption, m, typing)
                        music != null -> MusicPanel(music, m)
                        else -> Tools {
                            Tool("Split", painterResource(R.drawable.ic_cut), enabled = plan != null) { preview.pause(); m.split() }
                            Tool("Text", painterResource(R.drawable.ic_text), enabled = plan != null) { preview.pause(); m.addCaption() }
                            Tool("Aspect ratio", painterResource(R.drawable.ic_frame), panel == Panel.FRAME, enabled = plan != null) { toggle(Panel.FRAME) }
                            Tool("Music", painterResource(R.drawable.ic_music), enabled = plan != null) { if (p.music != null) m.selected = EditorModel.MUSIC else act.pickMusic() }
                        }
                    }
                }
            }
        }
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
        if (!t.isNeutral) TextButton({ m.settle(); set(Tone()) }, Modifier.padding(horizontal = 8.dp)) { Text("Reset colours") }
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
        Text("Video size: $w × $h", Modifier.padding(horizontal = 16.dp), style = hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CaptionPanel(c: Caption, m: EditorModel, typing: Boolean) {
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
        if (mixing) ColorMixer(c.color, m::settle) { v -> set("color") { it.copy(color = v) } }
        else {
            FontPicker(c) { l -> set(null) { it.copy(font = l) } }
            // Even steps on the slider feel even when the letters grow by factors.
            val low = ln(LETTERS.start)
            val high = ln(LETTERS.endInclusive)
            Slide("Text size", ln(c.size), low..high, "${(c.size * 100).roundToInt()}", m::settle) { v -> set("size") { it.copy(size = exp(v).coerceIn(LETTERS)) } }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Swatch("Mix your own colour", Brush.sweepGradient(RAINBOW), mixing) { m.settle(); mixing = !mixing }
            TEXT_COLORS.forEach { (name, argb) ->
                val color = Color(argb)
                Swatch(name, SolidColor(color), !mixing && c.color == color.toArgb()) { m.settle(); mixing = false; set(null) { it.copy(color = color.toArgb()) } }
            }
        }
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(c.bold && c.font.hasBold, { set(null) { it.copy(bold = !it.bold) } }, { Text("Bold", fontWeight = FontWeight.Bold) }, enabled = c.font.hasBold)
                FilterChip(c.italic, { set(null) { it.copy(italic = !it.italic) } }, { Text("Italic", fontStyle = FontStyle.Italic) })
                FilterChip(c.box, { set(null) { it.copy(box = !it.box) } }, { Text("Background") })
            }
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
private fun MusicPanel(music: Music, m: EditorModel) {
    fun set(key: String?, change: (Music) -> Music) = m.change(key) { it.copy(music = it.music?.let(change)) }
    Column {
        Slide("Music volume", music.volume, 0f..1f, "${(music.volume * 100).roundToInt()} %", m::settle) { v -> set("music") { it.copy(volume = (v * 20).roundToInt() / 20f) } }
        val latest = (music.length - 1_000_000).coerceAtLeast(0)
        if (latest > 0) Slide("Start the music at", music.from.toFloat(), 0f..latest.toFloat(), clock(music.from), m::settle) { v -> set("from") { it.copy(from = v.toLong() / 100_000 * 100_000) } }
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(music.loop, { set(null) { it.copy(loop = !it.loop) } }, { Text("Repeat") }, Modifier.padding(start = 8.dp))
            Spacer(Modifier.weight(1f))
            TextButton({ m.change { it.copy(music = null) } }) { Text("Remove") }
            TextButton({ m.settle(); m.selected = null }) { Text("Done") }
        }
    }
}
