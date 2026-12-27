package app.truecut.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.truecut.edit.Bars
import app.truecut.edit.Clip
import app.truecut.edit.Mask
import app.truecut.edit.Motion
import app.truecut.edit.Overlay
import app.truecut.edit.Pose
import app.truecut.edit.Project
import app.truecut.edit.Shot
import app.truecut.edit.VideoFacts
import app.truecut.edit.fills
import app.truecut.edit.fit
import app.truecut.edit.lookMatrix
import app.truecut.edit.pose
import app.truecut.edit.view
import app.truecut.media.Fonts
import app.truecut.media.Painter
import app.truecut.media.Pictures
import app.truecut.media.Probe
import app.truecut.media.Texts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

interface PreviewActions {
    fun attach(view: TextureView)
    fun overlay(id: Long, view: TextureView?)
    fun select(id: Long?)
    /** The new middle, in fractions of the picture. */
    fun place(id: Long, x: Float, y: Float)
    fun resize(id: Long, by: Float)
    /** The new angle in degrees. */
    fun turn(id: Long, to: Float)
    /** The fingers are gone. */
    fun moved()
}

/** Where a text or an overlay is, in pixels, and how it is turned around its middle. */
private class Place(val id: Long, val box: RectF, val angle: Float) {
    fun corner(): Offset = spin(Offset(box.right + 4, box.bottom + 4), angle)
    fun holds(at: Offset, room: Float) = spin(at, -angle).let { it.x in box.left - room..box.right + room && it.y in box.top - room..box.bottom + room }
    private fun spin(p: Offset, by: Float): Offset {
        val a = Math.toRadians(by.toDouble())
        val x = p.x - box.centerX()
        val y = p.y - box.centerY()
        return Offset(box.centerX() + (x * cos(a) - y * sin(a)).toFloat(), box.centerY() + (x * sin(a) + y * cos(a)).toFloat())
    }
}

/** Decoders are scarce on phones. */
private const val MOST_VIDEOS = 3

/** The picture as it will be exported. Texts and overlays can be tapped, dragged, and resized and turned at their corner or with two fingers. */
@Composable
fun PreviewBox(p: Project, canvas: Pair<Int, Int>, time: Long, playing: Boolean, selected: Long?, act: PreviewActions, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val scale = min(constraints.maxWidth / canvas.first.toFloat(), constraints.maxHeight / canvas.second.toFloat())
        val w = canvas.first * scale
        val h = canvas.second * scale
        if (w < 1 || h < 1) return@BoxWithConstraints
        val density = LocalDensity.current
        fun dp(px: Float) = with(density) { px.toDp() }
        val context = LocalContext.current
        val painter = remember { Painter(context.applicationContext, 60_000_000) }
        // Counts what was loaded, so that it is drawn again then.
        var loaded by remember { mutableIntStateOf(0) }
        val index = p.at(time)?.first
        val clip = index?.let { p.clips[it] }
        Box(Modifier.size(dp(w), dp(h)).background(Color.Black).clipToBounds()) {
            val v = if (clip == null || clip.motion == Motion.NONE) null else view(clip.motion, (time - p.startOf(index)) / clip.length.toFloat())
            Box(Modifier.fillMaxSize().graphicsLayer { if (v != null) { scaleX = v.scale; scaleY = v.scale; translationX = v.dx * w; translationY = v.dy * h } }) {
                Clips(p, clip, canvas, w, h, playing, time, act::attach)
            }

            // Transitions
            val lastW = min(w, 720f).roundToInt()
            val lastH = (lastW * h / w).roundToInt().coerceAtLeast(1)
            LaunchedEffect(p, lastW, lastH) {
                // Not for every step of a slider.
                delay(150)
                painter.missing(p, lastW, lastH).forEach { i -> withContext(Dispatchers.IO) { painter.loadLast(p, i, lastW, lastH) }; loaded++ }
            }
            Canvas(Modifier.fillMaxSize()) {
                loaded
                drawIntoCanvas { c -> painter.drawOverClips(c.nativeCanvas, p, time, size.width, size.height) { i -> if (i in painter.missing(p, lastW, lastH)) null else painter.loadLast(p, i, lastW, lastH) } }
            }

            // What is being edited is always shown the way it rests.
            fun poseOf(id: Long, enter: app.truecut.edit.Anim, leave: app.truecut.edit.Anim, start: Long, end: Long) = when {
                id == selected && !playing -> Pose.REST
                time in start until end -> pose(enter, leave, start, end, time)
                else -> null
            }
            var videos = 0
            p.overlays.forEach { o ->
                val facts = Probe.facts(o.uri)?.video ?: return@forEach
                val pose = poseOf(o.id, o.enter, o.leave, o.start, o.end)
                key(o.id) {
                    if (facts.still) {
                        LaunchedEffect(o.uri, o.size, o.crop, w) { if (!painter.ready(o, w)) { withContext(Dispatchers.IO) { runCatching { painter.load(o, w) } }; loaded++ } }
                        if (pose != null) Canvas(Modifier.fillMaxSize()) { loaded; drawIntoCanvas { painter.draw(it.nativeCanvas, o, pose, size.width, size.height) } }
                    } else if ((pose != null || time in o.start - 1_000_000 until o.end) && videos++ < MOST_VIDEOS) OverlayVideo(o, facts, pose ?: Pose(alpha = 0f), w, h, act)
                }
            }

            val texts = remember { Texts(Fonts.get(context)) }
            val shownTexts = p.captions.mapNotNull { c -> poseOf(c.id, c.enter, c.leave, c.start, c.end)?.let { c to it } }
            val places = p.overlays.filter { time in it.start until it.end || it.id == selected }.mapNotNull { o -> Probe.facts(o.uri)?.video?.let { Place(o.id, Painter.box(o, it, w, h), o.angle) } } +
                shownTexts.map { (c, _) -> Place(c.id, texts.lay(c, w, h).box, c.angle) }
            val latest by rememberUpdatedState(places)
            val chosen by rememberUpdatedState(selected)
            val actions by rememberUpdatedState(act)
            fun mine() = latest.firstOrNull { it.id == chosen }
            // What is being edited can be moved even where something else lies on top of it.
            fun hit(at: Offset) = mine()?.takeIf { it.holds(at, 0f) } ?: latest.lastOrNull { it.holds(at, 20f) }
            // Lines through the middle, while something is held there.
            var guides by remember { mutableStateOf(false to false) }
            Canvas(
                Modifier.fillMaxSize().semantics { contentDescription = "Preview" }
                    .pointerInput(w, h) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            var zoomed = false
                            var angle = mine()?.angle ?: 0f
                            do {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                val id = mine()?.id
                                if (id != null && e.changes.count { it.pressed } > 1) {
                                    actions.resize(id, e.calculateZoom())
                                    angle += e.calculateRotation()
                                    actions.turn(id, upright(angle))
                                    zoomed = true
                                }
                                // Also the finger that is lifted last must not move anything.
                                if (zoomed) e.changes.forEach { it.consume() }
                            } while (e.changes.any { it.pressed })
                            if (zoomed) actions.moved()
                        }
                    }
                    .pointerInput(w, h) { detectTapGestures { actions.select(hit(it)?.id) } }
                    .pointerInput(w, h) {
                        var id: Long? = null
                        var corner = false
                        var x = 0f
                        var y = 0f
                        var angle = 0f
                        fun done() { guides = false to false; actions.moved() }
                        detectDragGestures({ at ->
                            val m = mine()
                            corner = m != null && (at - m.corner()).getDistance() < 28.dp.toPx()
                            val held = if (corner) m else hit(at) ?: m
                            id = held?.id
                            if (held != null) { if (held.id != chosen) actions.select(held.id); x = held.box.centerX() / w; y = held.box.centerY() / h; angle = held.angle }
                        }, ::done, ::done) { change, by ->
                            change.consume()
                            val held = id ?: return@detectDragGestures
                            if (corner) {
                                // The middle stays where it is and the corner follows the finger.
                                val now = change.position - Offset(x * w, y * h)
                                val old = now - by
                                if (old.getDistance() > 1) {
                                    actions.resize(held, now.getDistance() / old.getDistance())
                                    var turned = Math.toDegrees((atan2(now.y, now.x) - atan2(old.y, old.x)).toDouble()).toFloat()
                                    if (turned > 180) turned -= 360 else if (turned < -180) turned += 360
                                    angle += turned
                                    actions.turn(held, upright(angle))
                                }
                            } else {
                                x = (x + by.x / w).coerceIn(0f, 1f)
                                y = (y + by.y / h).coerceIn(0f, 1f)
                                // The middle holds things a little.
                                val midX = abs(x - .5f) * w < 6.dp.toPx()
                                val midY = abs(y - .5f) * h < 6.dp.toPx()
                                guides = midX to midY
                                actions.place(held, if (midX) .5f else x, if (midY) .5f else y)
                            }
                        }
                    },
            ) {
                drawIntoCanvas { c -> shownTexts.forEach { (t, pose) -> texts.draw(c.nativeCanvas, t, pose, size.width, size.height) } }
                if (guides.first) drawLine(Encoded, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.5.dp.toPx())
                if (guides.second) drawLine(Encoded, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.5.dp.toPx())
                if (!playing) places.firstOrNull { it.id == selected }?.let {
                    val b = it.box
                    val color = if (p.captions.any { c -> c.id == it.id }) CaptionColor else OverlayColor
                    rotate(it.angle, Offset(b.centerX(), b.centerY())) {
                        drawRect(color, Offset(b.left - 4, b.top - 4), Size(b.width() + 8, b.height() + 8), style = Stroke(2.dp.toPx()))
                        drawCircle(Color.White, 9.dp.toPx(), Offset(b.right + 4, b.bottom + 4))
                        drawCircle(color, 7.dp.toPx(), Offset(b.right + 4, b.bottom + 4))
                    }
                }
            }
        }
    }
}

/** Holds an angle at a quarter turn when it is close to one. */
private fun upright(angle: Float): Float {
    val near = (angle / 90).roundToInt() * 90f
    val a = if (abs(angle - near) < 4) near else angle
    return ((a + 180) % 360 + 360) % 360 - 180
}

/** The clip under the playhead, with what fills the space next to it. */
@Composable
private fun BoxScope.Clips(p: Project, clip: Clip?, canvas: Pair<Int, Int>, w: Float, h: Float, playing: Boolean, time: Long, attach: (TextureView) -> Unit) {
    val density = LocalDensity.current
    fun dp(px: Float) = with(density) { px.toDp() }
    val fill = clip?.let(p::fills) ?: false
    val video = clip?.let { Probe.facts(it.uri)?.video }
    var view by remember { mutableStateOf<TextureView?>(null) }
    val still by produceState<Bitmap?>(null, clip?.uri, video?.still) {
        value = null
        if (video?.still == true) value = withContext(Dispatchers.IO) { runCatching { Pictures.load(clip.uri, 1440) }.getOrNull() }
    }
    val turned = clip != null && clip.turns % 2 == 1
    val sourceW = (video?.shownWidth ?: canvas.first).toFloat()
    val sourceH = (video?.shownHeight ?: canvas.second).toFloat()
    val f = if (turned) fit(sourceH, sourceW, clip!!.crop, w, h, fill) else fit(sourceW, sourceH, clip?.crop ?: app.truecut.edit.Area.ALL, w, h, fill)
    val beside = f.width < w - 2 || f.height < h - 2
    val color = p.bars.color
    if (beside && color != null) Box(Modifier.fillMaxSize().background(Color(color)))
    val paint = remember(clip) { Paint().apply { clip?.let { lookMatrix(it) }?.let { colorFilter = Painter.colorFilter(it) } } }
    if (beside && p.bars == Bars.BLUR && clip != null && video != null) {
        // A tiny copy of what is on the screen, drawn large.
        val small = remember { Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888) }
        Canvas(Modifier.fillMaxSize()) {
            time
            val from = if (video.still) still else view?.takeIf { it.isAvailable }?.getBitmap(small)
            from?.let { b -> drawIntoCanvas { Backdrop.draw(it.nativeCanvas, b, clip, video, size.width, size.height, paint.colorFilter) } }
        }
    }
    // The inner box shows the cropped part, the view inside it is the whole picture and mostly sticks out.
    Box(Modifier.align(Alignment.Center).requiredSize(dp(f.width), dp(f.height)).clipToBounds(), contentAlignment = Alignment.Center) {
        val whole = Modifier.offset { IntOffset((f.centerX - w / 2).roundToInt(), (f.centerY - h / 2).roundToInt()) }
            .requiredSize(dp(sourceW * f.scale), dp(sourceH * f.scale))
            // The mirroring comes first, so it has to be the inner one of the two.
            .graphicsLayer { rotationZ = (clip?.turns ?: 0) * 90f }
            .graphicsLayer { scaleX = if (clip?.mirror == true) -1f else 1f }
        AndroidView({ context -> TextureView(context).also { it.isOpaque = false; view = it; attach(it) } }, whole, update = { it.setLayerPaint(paint) })
        // The player's picture stays behind it, so that nothing has to be set up again afterwards.
        if (video?.still == true) Canvas(whole) {
            drawRect(Color.Black)
            still?.let { b -> drawIntoCanvas { it.nativeCanvas.drawBitmap(b, null, RectF(0f, 0f, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = paint.colorFilter }) } }
        }
    }
}

private object Backdrop {
    fun draw(canvas: android.graphics.Canvas, b: Bitmap, s: Shot, v: VideoFacts, w: Float, h: Float, filter: android.graphics.ColorFilter?) {
        val tiny = if (b.width <= 24) b else { var x = b; while (x.width > 48 && x.height > 1) x = Bitmap.createScaledBitmap(x, x.width / 2, x.height / 2, true); Bitmap.createScaledBitmap(x, 24, 24, true) }
        val lying = s.turns % 2 == 1
        val fullW = (if (lying) v.shownHeight else v.shownWidth).toFloat()
        val fullH = (if (lying) v.shownWidth else v.shownHeight).toFloat()
        val f = fit(fullW, fullH, s.crop, w, h, true)
        val m = android.graphics.Matrix().apply {
            postTranslate(-tiny.width / 2f, -tiny.height / 2f)
            postScale(v.shownWidth * f.scale / tiny.width * (if (s.mirror) -1 else 1), v.shownHeight * f.scale / tiny.height)
            postRotate(s.turns * 90f)
            postTranslate(f.centerX, f.centerY)
        }
        canvas.drawBitmap(tiny, m, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = filter })
    }
}

@Composable
private fun OverlayVideo(o: Overlay, v: VideoFacts, pose: Pose, w: Float, h: Float, act: PreviewActions) {
    val density = LocalDensity.current
    fun dp(px: Float) = with(density) { px.toDp() }
    val box = Painter.box(o, v, w, h)
    val lying = o.turns % 2 == 1
    val fullW = box.width() / o.crop.width
    val fullH = box.height() / o.crop.height
    val shape = when (o.mask) {
        Mask.NONE -> RectangleShape
        Mask.ROUND -> RoundedCornerShape(CornerRadius(min(box.width(), box.height()) * Painter.ROUNDING).let { androidx.compose.foundation.shape.CornerSize(it.x) })
        Mask.CIRCLE -> GenericShape { size, _ -> addOval(androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }
    }
    Box(
        Modifier.offset { IntOffset((box.left + pose.dx * w).roundToInt(), (box.top + pose.dy * h).roundToInt()) }.wrapContentSize(Alignment.TopStart, unbounded = true).size(dp(box.width()), dp(box.height()))
            .graphicsLayer {
                rotationZ = o.angle + pose.angle
                scaleX = pose.scale
                scaleY = pose.scale
                alpha = (o.opacity * pose.alpha).coerceIn(0f, 1f)
                this.shape = shape
                clip = true
            },
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            { TextureView(it).also { view -> view.isOpaque = false; act.overlay(o.id, view) } },
            Modifier.offset { IntOffset(((.5f - (o.crop.left + o.crop.right) / 2) * fullW).roundToInt(), ((.5f - (o.crop.top + o.crop.bottom) / 2) * fullH).roundToInt()) }
                .requiredSize(dp(if (lying) fullH else fullW), dp(if (lying) fullW else fullH))
                .graphicsLayer { rotationZ = o.turns * 90f }.graphicsLayer { scaleX = if (o.mirror) -1f else 1f },
            onRelease = { act.overlay(o.id, null) },
        )
    }
}
