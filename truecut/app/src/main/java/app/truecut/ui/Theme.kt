package app.truecut.ui

import android.app.Activity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val base = Color(0xff111816)
private fun mix(f: Float) = lerp(base, Color(0xffaac4bc), f)

val Exact = Color(0xff2fd0ac)
val Encoded = Color(0xffffb95c)
val CaptionColor = Color(0xff8f7bff)
val MusicColor = Color(0xff4aa8ff)
val OverlayColor = Color(0xffff8a5c)

private val colors = darkColorScheme(
    primary = Exact, onPrimary = Color(0xff00281f), primaryContainer = Color(0xff16463b), onPrimaryContainer = Color(0xffd5f5ec),
    secondaryContainer = Color(0xff16463b), onSecondaryContainer = Color(0xffd5f5ec), background = base, onBackground = Color(0xffe6efec), surface = base,
    onSurface = Color(0xffe6efec), surfaceVariant = mix(.14f), onSurfaceVariant = Color(0xffa9bab5), surfaceContainerLowest = base, surfaceContainerLow = mix(.05f),
    surfaceContainer = mix(.07f), surfaceContainerHigh = mix(.11f), surfaceContainerHighest = mix(.16f), outline = Color(0xff7b8c87), outlineVariant = mix(.2f),
    error = Color(0xffff8a80), onError = Color(0xff3b0905),
)

/** Always dark, so that the colours of the video are easy to judge. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let {
            WindowCompat.getInsetsController(it, view).apply { isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false }
        }
    }
    MaterialTheme(colorScheme = colors) { Surface(Modifier.fillMaxSize(), color = colors.background, content = content) }
}
