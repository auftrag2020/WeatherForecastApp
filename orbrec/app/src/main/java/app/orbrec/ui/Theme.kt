package app.orbrec.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.orbrec.Look
import app.orbrec.Settings

/** The app takes its accent from the colour of the ball. */
@Composable
fun AppTheme(s: Settings, content: @Composable () -> Unit) {
    val dark = when (s.look) { Look.SYSTEM -> isSystemInDarkTheme(); Look.LIGHT -> false; Look.DARK -> true }
    val accent = Color(s.ballColor)
    val colors = remember(accent, dark) { if (dark) darkColors(accent) else lightColors(accent) }
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let {
            it.decorView.setBackgroundColor(android.graphics.Color.rgb((colors.background.red * 255).toInt(), (colors.background.green * 255).toInt(), (colors.background.blue * 255).toInt()))
            WindowCompat.getInsetsController(it, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
    }
    MaterialTheme(colorScheme = colors, content = content)
}

private fun darkColors(accent: Color) = Color(0xff17151f).let { base ->
    fun mix(f: Float) = lerp(base, Color(0xffb9b2d6), f)
    val primary = lerp(accent, Color.White, if (accent.luminance() < .2f) .45f else .2f)
    val text = Color(0xffeceaf4)
    darkColorScheme(
        primary = primary, onPrimary = base, primaryContainer = lerp(base, accent, .35f), onPrimaryContainer = text,
        secondaryContainer = lerp(base, accent, .35f), onSecondaryContainer = text, background = base, onBackground = text, surface = base, onSurface = text,
        surfaceVariant = mix(.14f), onSurfaceVariant = Color(0xffb4b0c4), surfaceContainerLowest = base, surfaceContainerLow = mix(.05f),
        surfaceContainer = mix(.07f), surfaceContainerHigh = mix(.11f), surfaceContainerHighest = mix(.16f), outline = Color(0xff85819a), outlineVariant = mix(.2f),
    )
}

private fun lightColors(accent: Color) = Color(0xfff6f5fa).let { base ->
    val text = Color(0xff1d1a28)
    val primary = if (accent.luminance() > .18f) lerp(accent, Color.Black, .35f) else accent
    lightColorScheme(
        primary = primary, onPrimary = Color.White, primaryContainer = lerp(Color.White, accent, .22f), onPrimaryContainer = text,
        secondaryContainer = lerp(Color.White, accent, .22f), onSecondaryContainer = text, background = base, onBackground = text, surface = base, onSurface = text,
        surfaceVariant = Color(0xffe6e3ef), onSurfaceVariant = Color(0xff5a5669), surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
        surfaceContainer = Color.White, surfaceContainerHigh = Color(0xfff0eef6), surfaceContainerHighest = Color(0xffe6e3ef), outline = Color(0xff7b778c), outlineVariant = Color(0xffdad6e6),
    )
}
