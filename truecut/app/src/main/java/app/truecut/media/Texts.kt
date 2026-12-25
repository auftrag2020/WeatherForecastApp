package app.truecut.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.effect.TextOverlay
import app.truecut.edit.Caption
import kotlin.math.ceil
import kotlin.math.min

/** Draws the texts, the same way for the preview and for the finished video. */
object Texts {
    class Laid(val layout: StaticLayout, val box: RectF, val paint: TextPaint, val size: Float)

    fun lay(c: Caption, width: Float, height: Float): Laid {
        val size = c.size * min(width, height)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = c.color; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
        val room = (width * .94f - size * .6f).coerceAtLeast(1f)
        val wide = ceil(c.text.split('\n').maxOf { paint.measureText(it) }).coerceIn(1f, room).toInt()
        val layout = StaticLayout.Builder.obtain(c.text, 0, c.text.length, paint, wide).setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
        val w = layout.width + size * .6f
        val h = layout.height + size * .3f
        val left = c.x * width - w / 2
        val top = c.y * height - h / 2
        return Laid(layout, RectF(left, top, left + w, top + h), paint, size)
    }

    fun draw(canvas: Canvas, c: Caption, width: Float, height: Float) {
        if (c.text.isBlank()) return
        val t = lay(c, width, height)
        if (c.box) {
            // Dark behind light letters and light behind dark ones.
            val light = Color.luminance(c.color) > .4f
            canvas.drawRoundRect(t.box, t.size * .25f, t.size * .25f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (light) 0xa6000000.toInt() else 0xccffffff.toInt() })
        } else t.paint.setShadowLayer(t.size * .08f, 0f, t.size * .03f, if (Color.luminance(c.color) > .4f) 0xb3000000.toInt() else 0xb3ffffff.toInt())
        canvas.save()
        canvas.translate(t.box.left + t.size * .3f, t.box.top + t.size * .15f)
        t.layout.draw(canvas)
        canvas.restore()
    }
}

/** The texts as a layer over the finished video. A text overlay, because that is the kind Media3 can also put on HDR pictures. */
class TextLayer(private val captions: List<Caption>, private val width: Int, private val height: Int) : TextOverlay() {
    private var shown: List<Caption>? = null
    private var bitmap: Bitmap? = null

    override fun getText(presentationTimeUs: Long) = SpannableString("")

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val now = captions.filter { presentationTimeUs >= it.start && presentationTimeUs < it.end }
        bitmap?.let { if (now == shown) return it }
        // Always a new bitmap, because the previous one may still be on its way to the graphics chip.
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { b ->
            val canvas = Canvas(b)
            now.forEach { Texts.draw(canvas, it, width.toFloat(), height.toFloat()) }
            shown = now
            bitmap = b
        }
    }
}
