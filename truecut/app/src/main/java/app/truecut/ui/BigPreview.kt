package app.truecut.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.truecut.Preview
import app.truecut.R
import app.truecut.clock
import kotlinx.coroutines.delay

/** What lies over the preview while it fills the screen. The controls go away while the video plays, and a tap brings them back. */
@Composable
fun BoxScope.BigPreview(time: Long, length: Long, wide: Boolean, preview: Preview, seek: (Long) -> Unit, close: () -> Unit) {
    val activity = LocalActivity.current
    DisposableEffect(wide) {
        val before = activity?.requestedOrientation
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        activity?.requestedOrientation = if (wide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            bars?.show(WindowInsetsCompat.Type.systemBars())
            if (before != null) activity.requestedOrientation = before
        }
    }
    BackHandler(onBack = close)
    var controls by remember { mutableStateOf(true) }
    // Counts what was touched, because the controls stay a while after that.
    var touched by remember { mutableIntStateOf(0) }
    LaunchedEffect(preview.playing, touched) { if (preview.playing) { delay(2_500); controls = false } else controls = true }

    Box(Modifier.fillMaxSize().semantics { contentDescription = "Full screen" }.pointerInput(Unit) { detectTapGestures { controls = !controls; touched++ } })
    AnimatedVisibility(controls, Modifier.matchParentSize(), fadeIn(), fadeOut()) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            val dark = Color(0x99000000)
            IconButton(close, Modifier.align(Alignment.TopEnd).padding(12.dp).background(dark, CircleShape)) { Icon(Icons.Filled.Close, "Leave full screen", tint = Color.White) }
            Row(Modifier.align(Alignment.BottomCenter).padding(12.dp).background(dark, CircleShape).fillMaxWidth().padding(start = 4.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ touched++; if (preview.playing) preview.pause() else preview.play() }) {
                    if (preview.playing) Icon(painterResource(R.drawable.ic_pause), "Pause", tint = Color.White) else Icon(Icons.Filled.PlayArrow, "Play", Modifier.size(32.dp), Color.White)
                }
                var resume by remember { mutableStateOf<Boolean?>(null) }
                Slider(
                    time.toFloat().coerceIn(0f, length.toFloat()),
                    { if (resume == null) resume = preview.playing; touched++; seek(it.toLong()) },
                    Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = "Place in the video" },
                    valueRange = 0f..length.coerceAtLeast(1).toFloat(),
                    onValueChangeFinished = { if (resume == true) preview.play(); resume = null },
                )
                Text("${clock(time)} / ${clock(length)}", color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
