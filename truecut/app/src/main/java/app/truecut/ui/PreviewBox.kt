package app.truecut.ui

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.Tone
import app.truecut.edit.VideoFacts
import app.truecut.edit.colorMatrix
import app.truecut.edit.fit
import app.truecut.media.Texts
import kotlin.math.min
import kotlin.math.roundToInt

/** The picture as it will be exported, with the texts on top. Texts can be tapped and dragged. */
@Composable
fun PreviewBox(
    canvas: Pair<Int, Int>, clip: Clip?, video: VideoFacts?, captions: List<Caption>, time: Long, selected: Long?,
    attach: (TextureView) -> Unit, select: (Long?) -> Unit, move: (Long, Float, Float) -> Unit, moved: () -> Unit, modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val scale = min(constraints.maxWidth / canvas.first.toFloat(), constraints.maxHeight / canvas.second.toFloat())
        val w = canvas.first * scale
        val h = canvas.second * scale
        val density = LocalDensity.current
        fun dp(px: Float) = with(density) { px.toDp() }
        Box(Modifier.size(dp(w), dp(h)).background(Color.Black).clipToBounds()) {
            val turned = clip != null && clip.turns % 2 == 1
            val sourceW = (video?.shownWidth ?: canvas.first).toFloat()
            val sourceH = (video?.shownHeight ?: canvas.second).toFloat()
            val f = if (turned) fit(sourceH, sourceW, clip!!.crop, w, h) else fit(sourceW, sourceH, clip?.crop ?: app.truecut.edit.Area.ALL, w, h)
            // The inner box shows the cropped part, the view inside it is the whole picture and mostly sticks out.
            Box(Modifier.align(Alignment.Center).size(dp(f.width), dp(f.height)).clipToBounds(), contentAlignment = Alignment.Center) {
                AndroidView(
                    { context -> TextureView(context).also { it.isOpaque = false; attach(it) } },
                    Modifier.offset { IntOffset((f.centerX - w / 2).roundToInt(), (f.centerY - h / 2).roundToInt()) }
                        .requiredSize(dp(sourceW * f.scale), dp(sourceH * f.scale))
                        // The mirroring comes first, so it has to be the inner one of the two.
                        .graphicsLayer { rotationZ = (clip?.turns ?: 0) * 90f }
                        .graphicsLayer { scaleX = if (clip?.mirror == true) -1f else 1f },
                    update = { it.setLayerPaint(paint(clip?.tone ?: Tone())) },
                )
            }
            val shown = captions.filter { (time >= it.start && time < it.end) || it.id == selected }
            val latest by rememberUpdatedState(shown)
            val chosen by rememberUpdatedState(selected)
            fun hit(at: Offset) = latest.lastOrNull { c -> Texts.lay(c, w, h).box.let { b -> at.x in b.left - 20..b.right + 20 && at.y in b.top - 20..b.bottom + 20 } }
            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(w, h) { detectTapGestures { select(hit(it)?.id) } }
                    .pointerInput(w, h) {
                        var id: Long? = null
                        detectDragGestures({ id = hit(it)?.id ?: chosen?.takeIf { s -> latest.any { c -> c.id == s } }; id?.let(select) }, { moved() }, { moved() }) { change, by ->
                            change.consume()
                            id?.let { move(it, by.x / w, by.y / h) }
                        }
                    },
            ) {
                drawIntoCanvas { c -> shown.forEach { Texts.draw(c.nativeCanvas, it, size.width, size.height) } }
                shown.firstOrNull { it.id == selected }?.let {
                    val b = Texts.lay(it, size.width, size.height).box
                    drawRect(CaptionColor, Offset(b.left - 4, b.top - 4), Size(b.width() + 8, b.height() + 8), style = Stroke(2f * density.density))
                }
            }
        }
    }
}

private fun paint(tone: Tone): Paint = Paint().apply {
    if (tone.isNeutral) return@apply
    val rows = colorMatrix(tone)
    // Android counts colours from 0 to 255 and wants a column for transparency.
    colorFilter = ColorMatrixColorFilter(ColorMatrix(FloatArray(20) { i ->
        val row = i / 5
        val col = i % 5
        when { row == 3 -> if (col == 3) 1f else 0f; col == 3 -> 0f; col == 4 -> rows[row][3] * 255; else -> rows[row][col] }
    }))
}
