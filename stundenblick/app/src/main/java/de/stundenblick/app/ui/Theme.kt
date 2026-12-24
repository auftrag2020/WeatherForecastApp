package de.stundenblick.app.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import de.stundenblick.app.data.Settings
import de.stundenblick.app.data.ThemeMode

@Composable
fun isDark(s: Settings) = when (s.theme) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK, ThemeMode.AMOLED -> true
}

private fun scheme(accent: Color, dark: Boolean): ColorScheme = if (dark) {
    val base = Color(0xff121317)
    fun mix(f: Float) = lerp(base, lerp(accent, Color.White, .25f), f)
    val primary = lerp(accent, Color.White, .55f)
    darkColorScheme(
        primary = primary, onPrimary = lerp(accent, Color.Black, .6f), primaryContainer = lerp(accent, Color.Black, .4f), onPrimaryContainer = lerp(accent, Color.White, .85f),
        secondaryContainer = mix(.3f), onSecondaryContainer = Color(0xffe6e6ec), background = base, surface = base, onSurface = Color(0xffe6e6ec), onBackground = Color(0xffe6e6ec),
        surfaceVariant = mix(.16f), onSurfaceVariant = Color(0xffbfc1cc), surfaceContainerLowest = base, surfaceContainerLow = mix(.05f), surfaceContainer = mix(.08f),
        surfaceContainerHigh = mix(.11f), surfaceContainerHighest = mix(.15f), outline = Color(0xff8b8d99), outlineVariant = mix(.25f),
    )
} else {
    fun mix(f: Float) = lerp(Color.White, accent, f)
    val primary = if (accent.luminance() > .3f) lerp(accent, Color.Black, .45f) else accent
    lightColorScheme(
        primary = primary, onPrimary = Color.White, primaryContainer = mix(.2f), onPrimaryContainer = lerp(accent, Color.Black, .6f),
        secondaryContainer = mix(.18f), onSecondaryContainer = Color(0xff1a1b1f), background = mix(.03f), surface = mix(.03f), onSurface = Color(0xff1a1b1f), onBackground = Color(0xff1a1b1f),
        surfaceVariant = mix(.1f), onSurfaceVariant = Color(0xff50535d), surfaceContainerLowest = Color.White, surfaceContainerLow = mix(.05f), surfaceContainer = mix(.07f),
        surfaceContainerHigh = mix(.09f), surfaceContainerHighest = mix(.12f), outline = Color(0xff777a86), outlineVariant = mix(.25f),
    )
}

@Composable
fun AppTheme(s: Settings, content: @Composable () -> Unit) {
    val dark = isDark(s)
    val context = LocalContext.current
    val accent = s.accent
    val amoled = s.theme == ThemeMode.AMOLED
    val colors = remember(accent, dark, amoled) {
        val c = if (accent == 0 && Build.VERSION.SDK_INT >= 31) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else scheme(Color(if (accent == 0) 0xff3f51b5.toInt() else accent), dark)
        if (amoled) c.copy(background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainer = Color(0xff0c0c0e)) else c
    }
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        (context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = !dark }
    }
    MaterialTheme(colorScheme = colors, content = content)
}
