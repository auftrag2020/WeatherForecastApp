package app.truecut.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.GLES20
import android.text.Layout
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.CharacterStyle
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.effect.TextOverlay
import app.truecut.edit.Caption
import app.truecut.edit.Pose
import kotlin.math.ceil
import kotlin.math.min

/** Draws the texts, the same way for the preview and for the finished video. */
class Texts(private val fonts: Fonts) {
    class Laid(val layout: StaticLayout, val box: RectF, val paint: TextPaint, val size: Float)

    /** With fewer [letters] the others are there but can't be seen. */
    fun lay(c: Caption, width: Float, height: Float, letters: Int = c.text.length): Laid {
        val size = c.size * min(width, height)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = c.color; typeface = fonts.of(c) }
        val room = (width * .94f - size * .6f).coerceAtLeast(1f)
        val wide = ceil(c.text.split('\n').maxOf { paint.measureText(it) }).coerceIn(1f, room).toInt()
        val shown = if (letters >= c.text.length) c.text else SpannableString(c.text).apply { setSpan(Hidden, letters, length, 0) }
        val layout = StaticLayout.Builder.obtain(shown, 0, c.text.length, paint, wide).setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
        val w = layout.width + size * .6f
        val h = layout.height + size * .3f
        val left = c.x * width - w / 2
        val top = c.y * height - h / 2
        return Laid(layout, RectF(left, top, left + w, top + h), paint, size)
    }

    fun draw(canvas: Canvas, c: Caption, pose: Pose, width: Float, height: Float) {
        // Letters that aren't typed yet keep their place, so that nothing jumps.
        val letters = if (pose.letters < 1f) typed(c.text, pose.letters) else c.text.length
        if (c.text.isBlank() || letters == 0 || pose.alpha <= 0f || pose.scale <= 0f) return
        val t = lay(c, width, height, letters)
        val alpha = (c.opacity * pose.alpha).coerceIn(0f, 1f)
        canvas.save()
        canvas.translate(pose.dx * width, pose.dy * height)
        canvas.rotate(c.angle + pose.angle, t.box.centerX(), t.box.centerY())
        canvas.scale(pose.scale, pose.scale, t.box.centerX(), t.box.centerY())
        // Everything together, because letters and their shadow would show through each other. Letters and shadows can reach past the box.
        val layer = alpha < 1f
        if (layer) canvas.saveLayerAlpha(RectF(t.box).apply { inset(-t.size, -t.size) }, (alpha * 255).toInt())
        // Dark behind light letters and light behind dark ones.
        val light = Color.luminance(c.color) > .4f
        if (c.box) canvas.drawRoundRect(t.box, t.size * .25f, t.size * .25f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (light) 0xa6000000.toInt() else 0xccffffff.toInt() })
        else if (!c.outline) t.paint.setShadowLayer(t.size * .08f, 0f, t.size * .03f, if (light) 0xb3000000.toInt() else 0xb3ffffff.toInt())
        canvas.translate(t.box.left + t.size * .3f, t.box.top + t.size * .15f)
        if (c.outline) {
            t.paint.style = Paint.Style.STROKE
            t.paint.strokeWidth = t.size * .16f
            t.paint.strokeJoin = Paint.Join.ROUND
            t.paint.color = if (light) Color.BLACK else Color.WHITE
            t.layout.draw(canvas)
            t.paint.style = Paint.Style.FILL
            t.paint.color = c.color
        }
        t.layout.draw(canvas)
        if (layer) canvas.restore()
        canvas.restore()
    }

    /** How many characters are there, without cutting an emoji in half. */
    private fun typed(text: String, share: Float): Int {
        val n = (text.length * share).toInt()
        return if (n in 1 until text.length && Character.isLowSurrogate(text[n])) n - 1 else n
    }
}

private object Hidden : CharacterStyle() {
    // A shadow would still be seen, and emoji are only hidden by the transparency.
    override fun updateDrawState(p: TextPaint) { p.color = Color.TRANSPARENT; p.clearShadowLayer() }
}

/** Something that is drawn over the finished video. */
interface Drawing {
    /** What is drawn at this time. The same answer means the same picture, and null that there is nothing. */
    fun at(time: Long): Any?
    fun draw(canvas: Canvas, time: Long, width: Float, height: Float)
}

/** Drawings as a layer over the finished video. A text overlay, because that is the kind Media3 can also put on HDR pictures. */
class DrawingLayer(private val drawings: List<Drawing>, private val width: Int, private val height: Int) : TextOverlay() {
    private var shown: List<Any?>? = null
    private var bitmap: Bitmap? = null
    private var divide: GlProgram? = null
    /** What the texture shows, as in [shown]. */
    private var divided: List<Any?>? = null
    private var texture = 0
    private var frame = 0

    override fun getText(presentationTimeUs: Long) = SpannableString("")

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val now = drawings.map { it.at(presentationTimeUs) }
        val b = bitmap ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap = it }
        if (now == shown) return b
        // Always the same bitmap, because a new one for each picture of an animation would fill the phone's memory. Media3 sees that it was drawn on.
        b.eraseColor(0)
        val canvas = Canvas(b)
        drawings.forEachIndexed { i, d -> if (now[i] != null) d.draw(canvas, presentationTimeUs, width.toFloat(), height.toFloat()) }
        shown = now
        return b
    }

    /**
     * Android stores colours already multiplied by their opacity, and Media3 multiplies them once more. That would make
     * everything half transparent too dark, so the first multiplication is taken back here.
     */
    override fun getTextureId(presentationTimeUs: Long): Int {
        val from = super.getTextureId(presentationTimeUs)
        if (divided != null && divided === shown) return texture
        try {
            // Media3 is in the middle of drawing, so everything has to be left as it was.
            val before = IntArray(6)
            GLES20.glGetIntegerv(GLES20.GL_CURRENT_PROGRAM, before, 0)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, before, 1)
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, before, 2)
            if (texture == 0) { texture = GlUtil.createTexture(width, height, false); frame = GlUtil.createFboForTexture(texture) }
            val program = divide ?: GlProgram(COPY_VERTEX, DIVIDE).also { divide = it }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frame)
            GLES20.glViewport(0, 0, width, height)
            program.use()
            program.setSamplerTexIdUniform("uPicture", from, 0)
            program.drawAll()
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, before[1])
            GLES20.glViewport(before[2], before[3], before[4], before[5])
            GLES20.glUseProgram(before[0])
            divided = shown
        } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e, presentationTimeUs) }
        return texture
    }

    override fun release() {
        super.release()
        divide?.delete()
        divide = null
        if (texture != 0) { GlUtil.deleteFbo(frame); GlUtil.deleteTexture(texture) }
        texture = 0
        divided = null
    }

    private companion object {
        const val DIVIDE = "precision highp float; uniform sampler2D uPicture; varying vec2 vAt; void main() { vec4 c = texture2D(uPicture, vAt); gl_FragColor = vec4(c.a > 0.0 ? c.rgb / c.a : c.rgb, c.a); }"
    }
}
