package app.truecut.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.truecut.R
import app.truecut.edit.Area
import app.truecut.edit.Clip
import app.truecut.edit.VideoFacts
import app.truecut.edit.cropTo
import app.truecut.edit.dragCrop
import app.truecut.edit.shownSize
import kotlin.math.abs
import kotlin.math.min

private val SHAPES = listOf("Free" to null, "Original" to 0f, "16:9" to 16f / 9, "9:16" to 9f / 16, "1:1" to 1f, "4:3" to 4f / 3, "3:4" to 3f / 4)

/** Crops, turns and mirrors one clip on a still picture. */
@Composable
fun CropScreen(clip: Clip, video: VideoFacts, still: Bitmap?, cancel: () -> Unit, save: (Clip) -> Unit) {
    var c by remember { mutableStateOf(clip) }
    var shape by remember { mutableStateOf<Float?>(null) }
    val (fullW, fullH) = shownSize(c.copy(crop = Area.ALL), video)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(cancel) { Text("Cancel") }
            val size = shownSize(c, video)
            Text("${size.first} × ${size.second}", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Button({ save(c) }) { Text("Done") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            val density = LocalDensity.current
            val scale = min(constraints.maxWidth / fullW.toFloat(), constraints.maxHeight / fullH.toFloat())
            val w = fullW * scale
            val h = fullH * scale
            val now by rememberUpdatedState(c)
            val ratio by rememberUpdatedState(shape?.let { (if (it == 0f) fullW / fullH.toFloat() else it) * fullH / fullW })
            Box(Modifier.size(with(density) { w.toDp() }, with(density) { h.toDp() }), contentAlignment = Alignment.Center) {
                if (still != null) Image(
                    still.asImageBitmap(), null,
                    Modifier.requiredSize(with(density) { (video.shownWidth * scale).toDp() }, with(density) { (video.shownHeight * scale).toDp() })
                        .graphicsLayer { rotationZ = c.turns * 90f }.graphicsLayer { scaleX = if (c.mirror) -1f else 1f },
                    contentScale = ContentScale.FillBounds,
                )
                Canvas(
                    Modifier.fillMaxSize().semantics { contentDescription = "Crop frame" }.pointerInput(w, h) {
                        var x = 0
                        var y = 0
                        detectDragGestures({ at ->
                            // Near an edge or corner that one moves, elsewhere the whole frame does.
                            val near = 32.dp.toPx()
                            val a = now.crop
                            x = when { abs(at.x - a.left * w) < near -> -1; abs(at.x - a.right * w) < near -> 1; else -> 0 }
                            y = when { abs(at.y - a.top * h) < near -> -1; abs(at.y - a.bottom * h) < near -> 1; else -> 0 }
                        }) { change, by ->
                            change.consume()
                            c = now.copy(crop = dragCrop(now.crop, x, y, by.x / w, by.y / h, ratio))
                        }
                    },
                ) {
                    val a = c.crop
                    val shade = Color(0xa6000000)
                    val left = a.left * size.width; val right = a.right * size.width; val top = a.top * size.height; val bottom = a.bottom * size.height
                    drawRect(shade, Offset.Zero, Size(size.width, top))
                    drawRect(shade, Offset(0f, bottom), Size(size.width, size.height - bottom))
                    drawRect(shade, Offset(0f, top), Size(left, bottom - top))
                    drawRect(shade, Offset(right, top), Size(size.width - right, bottom - top))
                    for (i in 1..2) {
                        drawLine(Color(0x80ffffff), Offset(left + (right - left) * i / 3, top), Offset(left + (right - left) * i / 3, bottom))
                        drawLine(Color(0x80ffffff), Offset(left, top + (bottom - top) * i / 3), Offset(right, top + (bottom - top) * i / 3))
                    }
                    drawRect(Color.White, Offset(left, top), Size(right - left, bottom - top), style = Stroke(2.dp.toPx()))
                    val long = 22.dp.toPx()
                    val thick = 5.dp.toPx()
                    for ((px, sx) in listOf(left to 1, right to -1)) for ((py, sy) in listOf(top to 1, bottom to -1)) {
                        drawLine(Color.White, Offset(px, py), Offset(px + sx * long, py), thick)
                        drawLine(Color.White, Offset(px, py), Offset(px, py + sy * long), thick)
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SHAPES.forEach { (name, r) ->
                FilterChip(shape == r, {
                    shape = r
                    if (r != null) c = c.copy(crop = if (r == 0f) Area.ALL else cropTo(r * fullH / fullW))
                }, { Text(name) })
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ shape = null; c = c.copy(turns = (c.turns + 1) % 4, crop = c.crop.turned()) }) { Icon(painterResource(R.drawable.ic_turn), "Turn right") }
            // The mirroring happens before the turning, so on a picture lying on its side it needs half a turn more to look the same way round.
            IconButton({ c = c.copy(mirror = !c.mirror, turns = if (c.turns % 2 == 1) (c.turns + 2) % 4 else c.turns, crop = c.crop.mirrored()) }) { Icon(painterResource(R.drawable.ic_mirror), "Mirror") }
            Spacer(Modifier.weight(1f))
            TextButton({ shape = null; c = c.copy(turns = 0, mirror = false, crop = Area.ALL) }) { Text("Reset") }
        }
    }
}
