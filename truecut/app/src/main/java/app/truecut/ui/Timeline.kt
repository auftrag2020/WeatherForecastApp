package app.truecut.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.truecut.Edge
import app.truecut.Thumbs
import app.truecut.clock
import app.truecut.edit.Clip
import app.truecut.edit.Project
import app.truecut.edit.SHORTEST
import app.truecut.edit.Transition
import app.truecut.edit.VideoFacts
import app.truecut.edit.rows
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

interface TimelineActions {
    fun scrub(time: Long)
    fun scrubbing(on: Boolean)
    fun select(id: Long?)
    /** While an edge is dragged: shows the picture there. */
    fun peek(id: Long, sourceTime: Long)
    fun trim(id: Long, edge: Edge, to: Long)
    /** A text, overlay or sound got new times. [moved] when both changed together. */
    fun times(id: Long, start: Long, end: Long, moved: Boolean)
    /** The place between a clip and the one before it was tapped. */
    fun transition(id: Long)
}

/** Something that lies next to the clips. */
private class Item(val id: Long, val start: Long, val end: Long, val name: String, val kind: String, val color: Color, val row: Int)

/** Overlays on top, then texts, then sounds. What happens at the same time gets rows of its own. */
private fun items(p: Project, overlayName: (String) -> String): List<Item> {
    val total = p.length
    var above = 0
    fun <T> group(things: List<T>, color: Color, kind: String, id: (T) -> Long, name: (T) -> String, start: (T) -> Long, end: (T) -> Long): List<Item> {
        // After the video was shortened something can reach past its end. It keeps its times in case the video gets longer again.
        val seen = things.filter { start(it) < total }
        val rows = rows(seen.map { Triple(id(it), start(it), min(end(it), total)) })
        return seen.map { Item(id(it), start(it), min(end(it), total), name(it), kind, color, above + rows.getValue(id(it))) }.also { above += (rows.values.maxOrNull() ?: -1) + 1 }
    }
    return group(p.overlays, OverlayColor, "overlay", { it.id }, { overlayName(it.uri) }, { it.start }, { it.end }) +
        group(p.captions, CaptionColor, "text", { it.id }, { it.text.replace('\n', ' ') }, { it.start }, { it.end }) +
        group(p.sounds, MusicColor, "sound", { it.id }, { it.name }, { it.start }, { it.stops(total) })
}

private val CLIPS = 92.dp
private val ROW = 28.dp

/** Three rows are seen, for more it can be scrolled. */
fun timelineHeight(p: Project): Dp = CLIPS + ROW * min(3.3f, ((items(p) { "" }.maxOfOrNull { it.row } ?: -1) + 1).toFloat())

private val HANDLE = 22.dp

/**
 * Long videos are far wider than the screen, and Compose neither lays out boxes of any width nor lets them be wider than
 * their parent on its own. So only the part of a box near the screen is laid out. Gives how much is left out on both sides.
 */
private fun hidden(x: Int, w: Int, screen: Int) = max(0, min(-x - screen, w - 1)) to max(0, min(x + w - 2 * screen, w - 1))

/** A place in the timeline in pixels, which may stick out of the screen. */
private fun Modifier.place(x: Int, w: Int, top: Dp, height: Dp) =
    offset { IntOffset(x, top.roundToPx()) }.wrapContentWidth(Alignment.Start, unbounded = true).layout { m, c ->
        val p = m.measure(c.copy(minWidth = w, maxWidth = w))
        layout(p.width, p.height) { p.place(0, 0) }
    }.height(height)

/** The playhead stays in the middle and the clips move under it. */
@Composable
fun Timeline(p: Project, time: Long, selected: Long?, facts: (String) -> VideoFacts?, length: (String) -> Long, showCopyPoints: Boolean, act: TimelineActions, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    var dpPerSecond by remember(p.id) { mutableFloatStateOf(0f) }
    BoxWithConstraints(modifier.fillMaxWidth().clipToBounds()) {
        val width = constraints.maxWidth
        // At first the whole project fits next to the playhead, within reason.
        if (dpPerSecond == 0f) dpPerSecond = (maxWidth.value * .45f / max(.1f, p.length / 1e6f)).coerceIn(4f, 80f)
        val px = with(density) { dpPerSecond.dp.toPx() } / 1e6f
        val now by rememberUpdatedState(time)
        val total by rememberUpdatedState(p.length)
        val scale by rememberUpdatedState(px)
        val scroll = rememberScrollableState { by ->
            val to = (now - by / scale).roundToLong().coerceIn(0, total)
            val used = (now - to) * scale
            if (to != now) act.scrub(to)
            used
        }
        LaunchedEffect(scroll.isScrollInProgress) { act.scrubbing(scroll.isScrollInProgress) }
        fun x(t: Long) = (width / 2f + (t - now) * px).roundToInt()

        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.changes.count { it.pressed } > 1) {
                                dpPerSecond = (dpPerSecond * e.calculateZoom()).coerceIn(1f, 600f)
                                e.changes.forEach { it.consume() }
                            }
                        } while (e.changes.any { it.pressed })
                    }
                }
                .scrollable(scroll, Orientation.Horizontal)
                .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { act.select(null) }
                .semantics { contentDescription = "Timeline" },
        ) {
            Ruler(time, p.length, px, dpPerSecond)
            // While an edge is dragged the clips on that side move along, so that they neither cover it nor leave a gap.
            var dragged by remember(p) { mutableStateOf<Triple<Int, Edge, Float>?>(null) }
            p.clips.forEachIndexed { i, c ->
                val moved = dragged?.takeIf { (at, edge) -> if (edge == Edge.START) i < at else i > at }?.third ?: 0f
                val from = x(p.startOf(i)) + moved.roundToInt()
                val wide = (c.length * px).roundToInt()
                if (from < width && from + wide > 0) ClipBlock(c, i + 1, from, wide, width, px, selected == c.id, facts(c.uri), length(c.uri), showCopyPoints, { edge, by -> dragged = Triple(i, edge, by) }, act)
            }
            // The places where two clips meet.
            for (i in 1 until p.clips.size) {
                val at = x(p.startOf(i)) + (dragged?.takeIf { (n, edge) -> if (edge == Edge.START) i <= n else i > n }?.third ?: 0f).roundToInt()
                val c = p.clips[i]
                // The edges of a selected clip are there to be dragged.
                if (at in -60..width + 60 && dragged == null && c.id != selected && p.clips[i - 1].id != selected) Box(
                    Modifier.offset { IntOffset(at - 13.dp.roundToPx(), 41.dp.roundToPx()) }.size(26.dp).clip(CircleShape).clickable { act.transition(c.id) }.semantics { contentDescription = "Transition to clip ${i + 1}" },
                    contentAlignment = Alignment.Center,
                ) {
                    val on = c.enter != Transition.NONE
                    Box(Modifier.size(20.dp).rotate(45f).background(if (on) Encoded else Color(0xffe6efec), RoundedCornerShape(5.dp)).border(1.5.dp, Color(0xff00281f), RoundedCornerShape(5.dp)))
                }
            }
            val items = items(p) { if (facts(it)?.still == true) "Picture" else "Video" }
            Box(Modifier.padding(top = CLIPS).fillMaxSize().clipToBounds().verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().height(ROW * ((items.maxOfOrNull { it.row } ?: -1) + 1)))
                items.forEach { key(it.id) { Bar(it, x(it.start), width, px, selected == it.id, p.length, act) } }
            }
        }
        Box(Modifier.align(Alignment.TopCenter).fillMaxHeight().width(2.dp).background(Color.White))
    }
}

@Composable
private fun Ruler(time: Long, length: Long, px: Float, dpPerSecond: Float) {
    val step = listOf(.5f, 1f, 2f, 5f, 10f, 30f, 60f, 300f, 600f, 1800f).first { it * dpPerSecond > 56 || it == 1800f }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val stepUs = (step * 1e6f).toLong()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().height(18.dp)) {
        val half = constraints.maxWidth / 2f
        val first = max(0, ((time - half / px) / stepUs).toLong())
        var t = first * stepUs
        while (t <= length && half + (t - time) * px < constraints.maxWidth) {
            val at = t
            Text(
                if (step < 1) clock(at) else clock(at).substringBefore('.'),
                Modifier.offset { IntOffset((half + (at - time) * px + with(density) { 4.dp.toPx() }).roundToInt(), 0) }, color, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
            )
            t += stepUs
        }
    }
}

@Composable
private fun ClipBlock(
    c: Clip, number: Int, from: Int, wide: Int, screen: Int, px: Float, selected: Boolean, video: VideoFacts?, fileLength: Long, showCopyPoints: Boolean, dragged: (Edge, Float) -> Unit, act: TimelineActions,
) {
    // How far the edges have been dragged, in pixels.
    var left by remember(c) { mutableFloatStateOf(0f) }
    var right by remember(c) { mutableFloatStateOf(0f) }
    val perPixel = c.speed / px
    val start = (c.start + left * perPixel).roundToLong()
    val end = (c.end + right * perPixel).roundToLong()
    val fullX = from + left.roundToInt()
    val fullW = max(2, wide - left.roundToInt() + right.roundToInt())
    val (before, after) = hidden(fullX, fullW, screen)
    val x = fullX + before
    val w = fullW - before - after
    // The times at the edges of the part that is laid out.
    val first = start + (before * perPixel).roundToLong()
    val last = end - (after * perPixel).roundToLong()
    Box(Modifier.place(x, w, 22.dp, 64.dp).padding(horizontal = .5.dp)) {
        Box(
            Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .clickable { act.select(c.id) }.semantics { contentDescription = "Clip $number" },
        ) {
            Strip(c.copy(start = first, end = max(first + 1, last)), x, w, screen, px, video)
            if (showCopyPoints && video != null) CopyPoints(video.keyframes, first, last, x, w, screen, px / c.speed)
            if (w > 160) Text(
                listOfNotNull(clock(c.toTimeline(end - start)), if (c.blank) "black" else if (video?.still == true) "picture" else null, if (c.speed != 1f) speedLabel(c.speed) else null, if (c.volume == 0f) "muted" else null).joinToString("  "),
                Modifier.align(Alignment.BottomStart).padding(start = if (selected) HANDLE + 4.dp else 4.dp, bottom = 3.dp).background(Color(0xa6000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
            )
        }
        if (selected) {
            Box(Modifier.fillMaxSize().border(2.dp, Exact, RoundedCornerShape(8.dp)))
            val lowest = -c.start / perPixel
            val shortest = SHORTEST / perPixel
            Handle("Start of clip $number", Modifier.align(Alignment.CenterStart), { left = (left + it).coerceIn(lowest, max(lowest, wide - shortest)); dragged(Edge.START, left); act.peek(c.id, (c.start + left * perPixel).toLong()) }) {
                if (left != 0f) act.trim(c.id, Edge.START, (c.start + left * perPixel).roundToLong())
                // The cut can end up where it was before. Then the edge has to go back there.
                left = 0f
                dragged(Edge.START, 0f)
            }
            Handle("End of clip $number", Modifier.align(Alignment.CenterEnd), { right = (right + it).coerceIn(min(0f, shortest - wide), max(0f, (fileLength - c.end) / perPixel)); dragged(Edge.END, right); act.peek(c.id, (c.end + right * perPixel).toLong()) }) {
                if (right != 0f) act.trim(c.id, Edge.END, (c.end + right * perPixel).roundToLong())
                right = 0f
                dragged(Edge.END, 0f)
            }
        }
    }
}

@Composable
private fun Handle(name: String, modifier: Modifier, drag: (Float) -> Unit, done: () -> Unit) {
    val onDrag by rememberUpdatedState(drag)
    val onDone by rememberUpdatedState(done)
    Box(
        modifier.width(HANDLE).fillMaxHeight().background(Exact, RoundedCornerShape(8.dp)).semantics(mergeDescendants = true) { contentDescription = name }
            // The handle moves along with the finger, which this kind of dragging takes into account.
            .draggable(rememberDraggableState { onDrag(it) }, Orientation.Horizontal, onDragStopped = { onDone() }),
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(3.dp).height(24.dp).background(Color(0xff00281f), RoundedCornerShape(2.dp))) }
}

/** Still pictures along the clip. Their times are multiples of a power of two, so that zooming and trimming can reuse them. */
@Composable
private fun Strip(c: Clip, x: Int, w: Int, screen: Int, px: Float, video: VideoFacts?) {
    if (video == null) return
    val context = LocalContext.current
    val density = LocalDensity.current
    val high = with(density) { 64.dp.toPx() }
    val tile = (high * video.shownWidth / video.shownHeight).coerceIn(high * .45f, high * 1.8f)
    val step = (1e6 * 2.0.pow(ceil(log2((tile / px * c.speed / 1e6f).toDouble())))).toLong().coerceAtLeast(15_625)
    val perPixel = c.speed / px
    val firstSeen = c.start + (max(0, -x) * perPixel).toLong()
    val lastSeen = c.start + ((min(w, screen - x)) * perPixel).toLong()
    val times = (firstSeen / step..lastSeen / step).map { it * step }.take(80)
    val pictures by produceState(times.associateWith { Thumbs.cached(c.uri, it) }, c.uri, times) {
        value = times.associateWith { Thumbs.cached(c.uri, it) }
        times.forEach { t -> if (value[t] == null) Thumbs.load(context, c.uri, t)?.let { b -> value = value + (t to b) } }
    }
    Canvas(Modifier.fillMaxSize()) {
        times.forEach { t ->
            val b = pictures[t] ?: return@forEach
            val left = (t - c.start) / perPixel
            picture(b, left, step / perPixel, high)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.picture(b: Bitmap, left: Float, width: Float, height: Float) {
    // Fills the tile and cuts off what sticks out.
    val scale = max(width / b.width, height / b.height)
    val w = min(b.width, (width / scale).roundToInt()).coerceAtLeast(1)
    val h = min(b.height, (height / scale).roundToInt()).coerceAtLeast(1)
    drawImage(
        b.asImageBitmap(), IntOffset((b.width - w) / 2, (b.height - h) / 2), IntSize(w, h), IntOffset(left.roundToInt(), 0),
        IntSize(ceil(width).toInt(), height.roundToInt()), filterQuality = FilterQuality.Low,
    )
}

/** Small marks where a cut keeps the original data. */
@Composable
private fun CopyPoints(keyframes: LongArray, start: Long, end: Long, x: Int, w: Int, screen: Int, px: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val from = start + (max(0, -x) / px).toLong()
        val to = min(end, start + (min(w, screen - x) / px).toLong())
        var i = keyframes.binarySearch(from).let { if (it < 0) -it - 1 else it }
        val gap = 5.dp.toPx()
        var last = -gap
        while (i < keyframes.size && keyframes[i] <= to) {
            val at = (keyframes[i] - start) * px
            if (at - last >= gap) { drawRoundRect(Exact, Offset(at - 1.dp.toPx(), 0f), Size(2.dp.toPx(), 7.dp.toPx()), CornerRadius(2f)); last = at }
            i++
        }
    }
}

@Composable
private fun Bar(it: Item, x: Int, screen: Int, px: Float, selected: Boolean, length: Long, act: TimelineActions) {
    // How far the edges have been dragged, in pixels. When the whole bar is moved, both.
    var left by remember(it.start, it.end) { mutableFloatStateOf(0f) }
    var right by remember(it.start, it.end) { mutableFloatStateOf(0f) }
    val wide = ((it.end - it.start) * px).roundToInt()
    val shift = left.roundToInt()
    val w = max(8, wide - shift + right.roundToInt())
    val (before, after) = hidden(x + shift, w, screen)
    if (x + shift >= screen || x + shift + w <= 0) return
    fun save(moved: Boolean) {
        if (left != 0f || right != 0f) act.times(it.id, (it.start + left / px).roundToLong(), (it.end + right / px).roundToLong(), moved)
        left = 0f
        right = 0f
    }
    Box(Modifier.place(x + shift + before, w - before - after, ROW * it.row, 24.dp).padding(horizontal = .5.dp)) {
        Box(
            Modifier.fillMaxSize().background(it.color.copy(alpha = if (selected) .85f else .45f), RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp)).clickable { act.select(it.id) }
                .then(if (!selected) Modifier else Modifier.draggable(rememberDraggableState { by -> val d = by.coerceIn(-it.start * px - left, max(0f, (length - SHORTEST - it.start) * px - left)); left += d; right += d }, Orientation.Horizontal, onDragStopped = { save(true) })),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(it.name, Modifier.padding(horizontal = if (selected) HANDLE + 4.dp else 6.dp), Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) {
            val shortest = SHORTEST * px
            Handle("Start of ${it.kind}", Modifier.align(Alignment.CenterStart), { by -> left = (left + by).coerceIn(-it.start * px, max(-it.start * px, wide - shortest)) }, { save(false) })
            Handle("End of ${it.kind}", Modifier.align(Alignment.CenterEnd), { by -> right = (right + by).coerceIn(min(0f, shortest - wide), max(0f, (length - it.end) * px)) }, { save(false) })
        }
    }
}

fun speedLabel(s: Float) = String.format(java.util.Locale.ROOT, "%.2f", s).trimEnd('0').trimEnd('.') + "×"
