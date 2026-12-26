package app.truecut

import android.graphics.Bitmap
import android.graphics.Canvas
import app.truecut.edit.Caption
import app.truecut.edit.Lettering
import app.truecut.edit.Pose
import app.truecut.media.Fonts
import app.truecut.media.Texts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FontsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun everyFontDrawsItsOwnLetters() {
        val texts = Texts(Fonts.get(app))
        val rows = (Lettering.entries.size + 1) / 2
        val sheet = Bitmap.createBitmap(1800, rows * 130, Bitmap.Config.ARGB_8888)
        val all = Canvas(sheet).apply { drawColor(0xff30343c.toInt()) }
        val seen = mutableMapOf<Int, String>()
        Lettering.entries.forEachIndexed { i, l ->
            (if (l.hasBold) listOf(false, true) else listOf(false)).forEach { bold ->
                val b = Bitmap.createBitmap(900, 130, Bitmap.Config.ARGB_8888)
                texts.draw(Canvas(b), Caption(1, "${l.label} Größe Äü 12!", 0, 1, .5f, .5f, .38f, -1, i % 3 == 0, l, bold), Pose.REST, 900f, 130f)
                val pixels = IntArray(900 * 130).also { b.getPixels(it, 0, 900, 0, 0, 900, 130) }
                assertTrue(l.name, pixels.any { it == -1 })
                // The same text in every font, so that two equal pictures mean a font that didn't load.
                val same = Bitmap.createBitmap(900, 130, Bitmap.Config.ARGB_8888)
                texts.draw(Canvas(same), Caption(1, "Hamburg äß", 0, 1, .5f, .5f, .38f, -1, false, l, bold), Pose.REST, 900f, 130f)
                val hash = IntArray(900 * 130).also { same.getPixels(it, 0, 900, 0, 0, 900, 130) }.contentHashCode()
                assertEquals(null, seen.put(hash, "$l $bold"))
                if (bold || !l.hasBold) all.drawBitmap(b, i % 2 * 900f, i / 2 * 130f, null)
            }
        }
        File("build/shots").mkdirs()
        File("build/shots/fonts.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun everyFontComesWithItsLicence() {
        val files = app.assets.list("fonts")!!.filter { it.endsWith(".ttf") }.toSet()
        val used = Lettering.entries.filter { it.file.isNotEmpty() }.flatMap { l -> listOfNotNull("${l.file}.ttf", "${l.file}-Bold.ttf".takeIf { l.hasBold && l !in Fonts.VARIABLE }) }.toSet()
        assertEquals(used, files)
        val licences = app.assets.list("fonts/licenses")!!.map { it.removeSuffix(".txt") }
        assertTrue(files.all { f -> licences.any { f.removeSuffix(".ttf").removeSuffix("-Bold").removeSuffix("Black") in listOf(it, it.removeSuffix("Black")) } })
    }
}
