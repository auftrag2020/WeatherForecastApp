package app.truecut.media

import android.content.Context
import android.graphics.Typeface
import app.truecut.edit.Caption
import app.truecut.edit.Lettering
import java.util.concurrent.ConcurrentHashMap

/** Loads the fonts that come with the app. */
class Fonts private constructor(private val context: Context) {
    private val loaded = ConcurrentHashMap<Triple<Lettering, Boolean, Boolean>, Typeface>()

    fun of(c: Caption) = of(c.font, c.bold, c.italic)

    fun of(font: Lettering, bold: Boolean = false, italic: Boolean = false): Typeface = loaded.getOrPut(Triple(font, bold, italic)) {
        val style = (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0)
        if (font.file.isEmpty()) return@getOrPut Typeface.create("sans-serif", style)
        // Where a font has no bold or slanted letters of its own, Android draws them from the normal ones.
        val face = Typeface.createFromAsset(context.assets, "fonts/${font.file}${if (bold && font.hasBold) "-Bold" else ""}.ttf")
        Typeface.create(face, style)
    }

    companion object {
        @Volatile private var fonts: Fonts? = null
        fun get(context: Context) = fonts ?: synchronized(this) { fonts ?: Fonts(context.applicationContext).also { fonts = it } }
    }
}
