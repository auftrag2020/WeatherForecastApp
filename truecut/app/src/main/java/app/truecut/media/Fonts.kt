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
        val slant = if (italic) Typeface.ITALIC else Typeface.NORMAL
        if (font.file.isEmpty()) return@getOrPut Typeface.create("sans-serif", slant or if (bold) Typeface.BOLD else Typeface.NORMAL)
        // Bold only comes from real bold letters. Android would smear the others, and most of them are heavy already.
        val face = if (font in VARIABLE) Typeface.Builder(context.assets, "fonts/${font.file}.ttf").setFontVariationSettings("'wght' ${if (bold) 700 else 400}").build()
        else Typeface.createFromAsset(context.assets, "fonts/${font.file}${if (bold && font.hasBold) "-Bold" else ""}.ttf")
        // Slanted letters are drawn from the upright ones.
        if (italic) Typeface.create(face, slant) else face
    }

    companion object {
        /** One file with all weights. Their licence doesn't allow splitting it under the same name. */
        val VARIABLE = setOf(Lettering.PLAYFAIR, Lettering.DANCING, Lettering.ORBITRON)

        @Volatile private var fonts: Fonts? = null
        fun get(context: Context) = fonts ?: synchronized(this) { fonts ?: Fonts(context.applicationContext).also { fonts = it } }
    }
}
