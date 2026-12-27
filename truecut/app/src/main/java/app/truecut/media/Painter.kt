package app.truecut.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import app.truecut.edit.Area
import app.truecut.edit.Bars
import app.truecut.edit.Clip
import app.truecut.edit.Mask
import app.truecut.edit.Overlay
import app.truecut.edit.Pose
import app.truecut.edit.Project
import app.truecut.edit.Shot
import app.truecut.edit.Transition
import app.truecut.edit.fills
import app.truecut.edit.fit
import app.truecut.edit.lookMatrix
import app.truecut.edit.shownSize
import app.truecut.edit.transition
import app.truecut.edit.view
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Draws pictures, transitions and dark corners. The preview and the export use the same code, so they look the same. */
class Painter(private val context: Context, memory: Int) {
    private val pictures = object : LruCache<String, Bitmap>(memory) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    private val lasts = object : LruCache<String, Bitmap>(memory) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }

    // Overlays

    /** Loads the picture in about the size it is needed in, because shrinking it while drawing makes it look rough. */
    private fun sizeFor(o: Overlay, width: Float): Int {
        val v = Probe.facts(o.uri)?.video ?: return 0
        val (w, h) = shownSize(o, v)
        val scale = o.size * width / w
        // Steps, so that not every small change loads it again.
        var size = 256
        while (size < max(v.width, v.height) * scale && size < 4096) size *= 2
        return if (w > 0 && h > 0) size else 0
    }

    fun ready(o: Overlay, width: Float) = pictures.get("${o.uri} ${sizeFor(o, width)}") != null

    /** Blocking. */
    fun load(o: Overlay, width: Float): Bitmap {
        val size = sizeFor(o, width)
        val key = "${o.uri} $size"
        return pictures.get(key) ?: Pictures.load(o.uri, size).also { pictures.put(key, it) }
    }

    fun draw(canvas: Canvas, o: Overlay, pose: Pose, width: Float, height: Float) {
        val v = Probe.facts(o.uri)?.video ?: return
        val size = sizeFor(o, width)
        // While another size is loading, any other one is better than nothing.
        val b = pictures.get("${o.uri} $size") ?: generateSequence(256) { it * 2 }.takeWhile { it <= 4096 }.firstNotNullOfOrNull { pictures.get("${o.uri} $it") } ?: return
        val box = box(o, v, width, height)
        canvas.save()
        canvas.translate(box.centerX() + pose.dx * width, box.centerY() + pose.dy * height)
        canvas.rotate(o.angle + pose.angle)
        canvas.scale(pose.scale, pose.scale)
        val at = RectF(-box.width() / 2, -box.height() / 2, box.width() / 2, box.height() / 2)
        picture(canvas, b, o, at, o.mask, (o.opacity * pose.alpha).coerceIn(0f, 1f), null)
        canvas.restore()
    }

    // Between and over the clips

    private fun key(p: Project, index: Int, w: Int, h: Int) = p.clips[index].let { "$it ${p.bars} ${p.frame?.fill} $w $h" }

    /** The transitions whose last picture isn't loaded yet. */
    fun missing(p: Project, w: Int, h: Int) = p.clips.indices.filter { i -> p.transition(i)?.first?.frozen == true && lasts.get(key(p, i - 1, w, h)) == null }

    /** Blocking. The last picture of the clip before this one, the way it looks in the finished video. */
    fun loadLast(p: Project, index: Int, w: Int, h: Int): Bitmap? {
        val key = key(p, index - 1, w, h)
        lasts.get(key)?.let { return it }
        val c = p.clips[index - 1]
        val v = Probe.facts(c.uri)?.video ?: return null
        val b = (if (v.still) Pictures.load(c.uri) else Pictures.frame(context, c.uri, max(c.start, c.end - 10_000))) ?: return null
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { made ->
            val canvas = Canvas(made)
            val m = view(c.motion, 1f)
            canvas.save()
            canvas.translate(w * (.5f + m.dx), h * (.5f + m.dy))
            canvas.scale(m.scale, m.scale)
            canvas.translate(-w / 2f, -h / 2f)
            clip(canvas, b, c, p, w.toFloat(), h.toFloat())
            canvas.restore()
            vignette(canvas, c.vignette, w.toFloat(), h.toFloat())
            lasts.put(key, made)
        }
    }

    /** A clip's picture with everything next to it. */
    fun clip(canvas: Canvas, b: Bitmap, c: Clip, p: Project, width: Float, height: Float) {
        val fill = p.fills(c)
        val v = Probe.facts(c.uri)?.video ?: return
        canvas.drawColor(p.bars.color ?: Color.BLACK)
        val filter = lookMatrix(c)?.let(::colorFilter)
        val (sw, sh) = shownSize(c, v)
        if (p.bars == Bars.BLUR && !fill) {
            val tiny = tiny(b, c, sw, sh, width, height)
            canvas.drawBitmap(tiny, null, RectF(0f, 0f, width, height), Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = filter })
        }
        val f = fit(sw.toFloat(), sh.toFloat(), Area.ALL, width, height, fill)
        val box = RectF(f.centerX - f.width / 2, f.centerY - f.height / 2, f.centerX + f.width / 2, f.centerY + f.height / 2)
        picture(canvas, b, c, box, Mask.NONE, 1f, filter)
    }

    /** So small that it is blurred when it is drawn large. */
    private fun tiny(b: Bitmap, c: Shot, sw: Int, sh: Int, width: Float, height: Float): Bitmap {
        val w = if (width > height) 32 else max(4, (32 * width / height).toInt())
        val h = max(4, (w * height / width).toInt())
        // In steps, because one large step would skip most of the picture.
        var step = Bitmap.createBitmap(w * 8, h * 8, Bitmap.Config.ARGB_8888)
        val f = fit(sw.toFloat(), sh.toFloat(), Area.ALL, w * 8f, h * 8f, true)
        val half = b.let { var x = it; while (x.width > w * 24 && x.width > 2 && x.height > 2) x = Bitmap.createScaledBitmap(x, x.width / 2, x.height / 2, true); x }
        picture(Canvas(step), half, c, RectF(f.centerX - f.width / 2, f.centerY - f.height / 2, f.centerX + f.width / 2, f.centerY + f.height / 2), Mask.NONE, 1f, null)
        repeat(3) { step = Bitmap.createScaledBitmap(step, step.width / 2, step.height / 2, true) }
        return step
    }

    /** What is drawn at this time. The same answer means the same picture, and null that there is nothing. */
    fun overClips(p: Project, time: Long): Any? {
        val (i, _) = p.at(time) ?: return null
        val c = p.clips[i]
        val into = time - p.startOf(i)
        val from = p.transition(i)?.takeIf { (t, d) -> into < if (t.frozen) d else d / 2 }
        val next = p.transition(i + 1)?.takeIf { (t, d) -> !t.frozen && c.length - into < d / 2 }
        return if (from == null && next == null) c.vignette.takeIf { it > 0f } else Triple(i, into, c)
    }

    fun drawOverClips(canvas: Canvas, p: Project, time: Long, width: Float, height: Float, last: (Int) -> Bitmap?) {
        val (i, _) = p.at(time) ?: return
        val c = p.clips[i]
        vignette(canvas, c.vignette, width, height)
        val into = time - p.startOf(i)
        p.transition(i)?.let { (t, d) ->
            if (t.frozen && into < d) last(i)?.let { transition(canvas, t, it, into / d.toFloat(), width, height) }
            if (!t.frozen && into < d / 2) canvas.drawColor(faded(t, 1 - into / (d / 2f)))
        }
        p.transition(i + 1)?.let { (t, d) ->
            val left = c.length - into
            if (!t.frozen && left < d / 2) canvas.drawColor(faded(t, 1 - left / (d / 2f)))
        }
    }

    private fun faded(t: Transition, alpha: Float) = Color.argb((alpha.coerceIn(0f, 1f) * 255).toInt(), if (t == Transition.WHITE) 255 else 0, if (t == Transition.WHITE) 255 else 0, if (t == Transition.WHITE) 255 else 0)

    private fun transition(canvas: Canvas, t: Transition, last: Bitmap, p: Float, w: Float, h: Float) {
        // Slow at both ends.
        val q = p * p * (3 - 2 * p)
        val whole = RectF(0f, 0f, w, h)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.save()
        when (t) {
            Transition.DISSOLVE -> paint.alpha = ((1 - p) * 255).toInt()
            Transition.SLIDE_LEFT -> canvas.translate(-q * w, 0f)
            Transition.SLIDE_UP -> canvas.translate(0f, -q * h)
            Transition.WIPE -> {
                // A soft edge that runs over the picture.
                val edge = w * .12f
                val x = q * (w + edge)
                paint.shader = BitmapShader(last, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(w / last.width, h / last.height) }) }
                    .let { android.graphics.ComposeShader(LinearGradient(x - edge, 0f, x, 0f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP), it, android.graphics.PorterDuff.Mode.SRC_IN) }
                canvas.drawRect(whole, paint)
                canvas.restore()
                return
            }
            Transition.CIRCLE -> canvas.clipOutPath(Path().apply { addCircle(w / 2, h / 2, q * hypot(w, h) / 2, Path.Direction.CW) })
            Transition.ZOOM -> { canvas.scale(1 + q, 1 + q, w / 2, h / 2); paint.alpha = ((1 - p) * 255).toInt() }
            Transition.SPIN -> { canvas.rotate(q * 90, w / 2, h / 2); canvas.scale(1 - q, 1 - q, w / 2, h / 2); paint.alpha = ((1 - q) * 255).toInt() }
            else -> {}
        }
        canvas.drawBitmap(last, null, whole, paint)
        canvas.restore()
    }

    companion object {
        /** Where an overlay is while it rests, before it is turned by its angle. */
        fun box(o: Overlay, v: app.truecut.edit.VideoFacts, width: Float, height: Float): RectF {
            val (sw, sh) = shownSize(o, v)
            val w = o.size * width
            val h = w * sh / sw
            return RectF(o.x * width - w / 2, o.y * height - h / 2, o.x * width + w / 2, o.y * height + h / 2)
        }

        /** Corners of a [Mask.ROUND], as a fraction of the shorter side. */
        const val ROUNDING = .12f

        fun colorFilter(rows: Array<FloatArray>): ColorFilter =
            // Android counts colours from 0 to 255 and wants a column for transparency.
            ColorMatrixColorFilter(ColorMatrix(FloatArray(20) { i ->
                val row = i / 5
                val col = i % 5
                when { row == 3 -> if (col == 3) 1f else 0f; col == 3 -> 0f; col == 4 -> rows[row][3] * 255; else -> rows[row][col] }
            }))

        /** Fills the box with the cropped, turned and mirrored picture. */
        private fun picture(canvas: Canvas, b: Bitmap, s: Shot, box: RectF, mask: Mask, alpha: Float, filter: ColorFilter?) {
            val fullW = box.width() / s.crop.width
            val fullH = box.height() / s.crop.height
            val lying = s.turns % 2 == 1
            val m = Matrix().apply {
                postTranslate(-b.width / 2f, -b.height / 2f)
                postScale((if (lying) fullH else fullW) / b.width * (if (s.mirror) -1 else 1), (if (lying) fullW else fullH) / b.height)
                postRotate(s.turns * 90f)
                postTranslate(box.left + (.5f - s.crop.left) * fullW, box.top + (.5f - s.crop.top) * fullH)
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
                this.alpha = (alpha * 255).toInt()
                colorFilter = filter
            }
            val r = min(box.width(), box.height()) * ROUNDING
            when (mask) { Mask.NONE -> canvas.drawRect(box, paint); Mask.ROUND -> canvas.drawRoundRect(box, r, r, paint); Mask.CIRCLE -> canvas.drawOval(box, paint) }
        }

        private fun vignette(canvas: Canvas, strength: Float, w: Float, h: Float) {
            if (strength <= 0f) return
            canvas.save()
            canvas.translate(w / 2, h / 2)
            canvas.scale(w / 2, h / 2)
            val dark = Color.argb((strength * 230).toInt(), 0, 0, 0)
            canvas.drawRect(-1f, -1f, 1f, 1f, Paint().apply { isDither = true; shader = RadialGradient(0f, 0f, 1.45f, intArrayOf(0, 0, dark), floatArrayOf(0f, .4f, 1f), Shader.TileMode.CLAMP) })
            canvas.restore()
        }
    }
}
