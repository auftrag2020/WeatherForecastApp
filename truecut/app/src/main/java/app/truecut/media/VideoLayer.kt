package app.truecut.media

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import app.truecut.edit.Bars
import app.truecut.edit.Mask
import app.truecut.edit.Overlay
import app.truecut.edit.Shot
import app.truecut.edit.pose
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal const val COPY_VERTEX = "attribute vec4 aPosition; varying vec2 vAt; void main() { gl_Position = aPosition; vAt = aPosition.xy * .5 + .5; }"
private const val COPY = "precision highp float; uniform sampler2D uPicture; varying vec2 vAt; void main() { gl_FragColor = texture2D(uPicture, vAt); }"

internal fun GlProgram.drawAll() {
    setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    bindAttributesAndUniforms()
    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    GlUtil.checkGlError()
}

/** Puts a video over the finished picture while it is encoded. It is decoded here, picture by picture, in step with the others. */
class VideoLayer(private val app: Context, private val o: Overlay) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean) = Program(app, o)

    class Program(private val app: Context, private val o: Overlay) : BaseGlShaderProgram(false, 1) {
        private val copy = GlProgram(COPY_VERTEX, COPY)
        private val layer = GlProgram(
            "attribute vec4 aPosition; attribute vec4 aFrom; attribute vec4 aInside; uniform mat4 uTurn; varying vec2 vFrom; varying vec2 vInside;" +
                "void main() { gl_Position = aPosition; vFrom = (uTurn * aFrom).xy; vInside = aInside.xy; }",
            """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES uVideo;
            uniform vec2 uHalf;
            uniform float uRound;
            uniform float uOval;
            uniform float uAlpha;
            varying vec2 vFrom;
            varying vec2 vInside;
            void main() {
              // How far outside the shape this point is, in pixels.
              vec2 d = abs(vInside) - uHalf + uRound;
              float out1 = length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - uRound;
              float out2 = (length(vInside / uHalf) - 1.0) * min(uHalf.x, uHalf.y);
              float seen = clamp(0.5 - mix(out1, out2, uOval), 0.0, 1.0);
              gl_FragColor = vec4(texture2D(uVideo, vFrom).rgb, seen * uAlpha);
            }
            """.trimIndent(),
        )
        private val facts = Probe.facts(o.uri)!!.video!!
        private var size = Size(1, 1)
        private var frames: Frames? = null

        override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight).also { size = it }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                copy.use()
                copy.setSamplerTexIdUniform("uPicture", inputTexId, 0)
                copy.drawAll()
                if (presentationTimeUs < o.start) return
                if (presentationTimeUs >= o.end) { frames?.release(); frames = null; return }
                val f = frames ?: Frames(app, o.uri, o.from).also { frames = it }
                if (f.show(o.from + presentationTimeUs - o.start)) draw(f, presentationTimeUs)
            } catch (e: Exception) { throw VideoFrameProcessingException.from(e, presentationTimeUs) }
        }

        private fun draw(f: Frames, time: Long) {
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            val p = pose(o.enter, o.leave, o.start, o.end, time)
            val box = Painter.box(o, facts, w, h)
            val halfW = box.width() * p.scale / 2
            val halfH = box.height() * p.scale / 2
            if (halfW < 1 || halfH < 1) return
            val turn = Math.toRadians((o.angle + p.angle).toDouble())
            val corners = listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)
            fun of(value: (Float, Float) -> Pair<Float, Float>) = FloatArray(16) { i -> val v = value(corners[i / 4].first, corners[i / 4].second); when (i % 4) { 0 -> v.first; 1 -> v.second; 2 -> 0f; else -> 1f } }
            layer.use()
            layer.setBufferAttribute("aPosition", of { x, y ->
                val px = box.centerX() + p.dx * w + (x * halfW * cos(turn) - y * halfH * sin(turn)).toFloat()
                val py = box.centerY() + p.dy * h + (x * halfW * sin(turn) + y * halfH * cos(turn)).toFloat()
                // Pixels count from the top, OpenGL from the bottom.
                px / w * 2 - 1 to 1 - py / h * 2
            }, 4)
            layer.setBufferAttribute("aFrom", of { x, y -> stored(o, facts.rotation, (x + 1) / 2, (y + 1) / 2).let { (u, v) -> u to 1 - v } }, 4)
            layer.setBufferAttribute("aInside", of { x, y -> x * halfW to y * halfH }, 4)
            layer.setSamplerTexIdUniform("uVideo", f.texture, 0)
            layer.setFloatsUniform("uTurn", f.transform)
            layer.setFloatsUniform("uHalf", floatArrayOf(halfW, halfH))
            layer.setFloatUniform("uRound", if (o.mask == Mask.ROUND) min(halfW, halfH) * 2 * Painter.ROUNDING else 0f)
            layer.setFloatUniform("uOval", if (o.mask == Mask.CIRCLE) 1f else 0f)
            layer.setFloatUniform("uAlpha", (o.opacity * p.alpha).coerceIn(0f, 1f))
            layer.bindAttributesAndUniforms()
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ZERO, GLES20.GL_ONE)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisable(GLES20.GL_BLEND)
            GlUtil.checkGlError()
        }

        override fun release() {
            super.release()
            frames?.release()
            frames = null
            copy.delete()
            layer.delete()
        }
    }

    companion object {
        /** Where a point of the shown part is in the picture as it is stored. All in fractions, from the top left. */
        fun stored(s: Shot, rotation: Int, u: Float, v: Float): Pair<Float, Float> {
            var x = s.crop.left + u * s.crop.width
            var y = s.crop.top + v * s.crop.height
            fun back(quarters: Int) = repeat(quarters) { val old = x; x = y; y = 1 - old }
            back(s.turns)
            if (s.mirror) x = 1 - x
            back(rotation / 90)
            return x to y
        }
    }
}

/** Decodes a video onto a texture, forwards only. Must be used on the thread that OpenGL runs on. */
private class Frames(context: Context, uri: String, from: Long) {
    val texture = GlUtil.createExternalTexture()
    val transform = FloatArray(16)
    private val thread = HandlerThread("overlay").apply { start() }
    private val arrived = Semaphore(0)
    private val target = SurfaceTexture(texture).apply { setOnFrameAvailableListener({ arrived.release() }, Handler(thread.looper)) }
    private val surface = Surface(target)
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    /** A decoded picture that isn't shown yet, and its time. */
    private var waiting: Pair<Int, Long>? = null
    private var shown = false
    private var fed = false
    private var ended = false

    init {
        extractor.setDataSource(context, Uri.parse(Probe.source(uri)), null)
        val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
        extractor.selectTrack(track)
        extractor.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val format = extractor.getTrackFormat(track)
        // The turning is done together with everything else.
        format.setInteger(MediaFormat.KEY_ROTATION, 0)
        if (Build.VERSION.SDK_INT >= 31) format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, surface, null, 0)
        codec.start()
    }

    /** Brings the picture for this time onto the texture. Says whether there is one. */
    fun show(time: Long): Boolean {
        var best: Int? = null
        while (true) {
            val next = waiting ?: decode() ?: break
            waiting = next
            // The first one is shown even if it is a little late.
            if (next.second > time && (shown || best != null)) break
            best?.let { codec.releaseOutputBuffer(it, false) }
            best = next.first
            waiting = null
            if (next.second > time) break
        }
        best?.let {
            codec.releaseOutputBuffer(it, true)
            if (!arrived.tryAcquire(5, TimeUnit.SECONDS)) throw IOException("The overlay's decoder stopped answering")
            target.updateTexImage()
            target.getTransformMatrix(transform)
            shown = true
        }
        return shown
    }

    private fun decode(): Pair<Int, Long>? {
        val limit = System.nanoTime() + 10_000_000_000
        while (!ended) {
            if (!fed) codec.dequeueInputBuffer(0).let { i ->
                if (i < 0) return@let
                val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                else { codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0); extractor.advance() }
            }
            val out = codec.dequeueOutputBuffer(info, 5_000)
            if (out >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                if (info.size > 0 || !ended) return out to info.presentationTimeUs
                codec.releaseOutputBuffer(out, false)
            } else if (System.nanoTime() > limit) throw IOException("The overlay's decoder stopped answering")
        }
        return null
    }

    fun release() {
        try { codec.stop() } catch (_: IllegalStateException) {}
        codec.release()
        extractor.release()
        surface.release()
        target.release()
        thread.quitSafely()
        GlUtil.deleteTexture(texture)
    }
}

/** Brings a clip to the finished shape and fills the space next to it with a colour or with a blurred version of itself. */
class BarsEffect(private val width: Int, private val height: Int, private val bars: Bars) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean) = Program(width, height, bars, useHdr)

    class Program(private val width: Int, private val height: Int, private val bars: Bars, private val hdr: Boolean) : BaseGlShaderProgram(hdr, 1) {
        private val vertex = "attribute vec4 aPosition; uniform vec2 uZoom; varying vec2 vAt; void main() { gl_Position = aPosition; vAt = aPosition.xy * uZoom * .5 + .5; }"
        private val sharp = GlProgram(vertex, COPY)
        /** Looks at many points around each one. */
        private val soft = GlProgram(vertex, """
            precision highp float;
            uniform sampler2D uPicture;
            uniform vec2 uStep;
            varying vec2 vAt;
            void main() {
              vec4 sum = vec4(0.0);
              float all = 0.0;
              for (int x = -4; x <= 4; x++) for (int y = -4; y <= 4; y++) {
                float weight = exp(-float(x * x + y * y) / 8.0);
                sum += texture2D(uPicture, clamp(vAt + vec2(float(x), float(y)) * uStep, 0.002, 0.998)) * weight;
                all += weight;
              }
              gl_FragColor = sum / all;
            }
        """.trimIndent())
        private var inputW = 1
        private var inputH = 1
        private val small = IntArray(2)
        private val smallFrame = IntArray(2)
        private val smallW = if (width > height) 96 else max(8, 96 * width / height)
        private val smallH = max(8, smallW * height / width)

        override fun configure(inputWidth: Int, inputHeight: Int): Size { inputW = inputWidth; inputH = inputHeight; return Size(width, height) }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                val target = IntArray(1)
                GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
                val shape = inputW / inputH.toFloat() / (width / height.toFloat())
                val c = bars.color
                if (c != null) {
                    GLES20.glClearColor((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                } else {
                    // First very small, so that a wide blur needs few points.
                    if (small[0] == 0) for (i in 0..1) { small[i] = GlUtil.createTexture(smallW, smallH, hdr); smallFrame[i] = GlUtil.createFboForTexture(small[i]) }
                    // Only the part of the clip that fills the whole picture.
                    val zoom = if (shape > 1) floatArrayOf(1 / shape, 1f) else floatArrayOf(1f, shape)
                    GlUtil.focusFramebufferUsingCurrentContext(smallFrame[0], smallW, smallH)
                    blur(inputTexId, zoom, zoom[0] / smallW / 4, zoom[1] / smallH / 4)
                    GlUtil.focusFramebufferUsingCurrentContext(smallFrame[1], smallW, smallH)
                    blur(small[0], floatArrayOf(1f, 1f), 1f / smallW, 1f / smallH)
                    GlUtil.focusFramebufferUsingCurrentContext(target[0], width, height)
                    blur(small[1], floatArrayOf(1f, 1f), .5f / smallW, .5f / smallH)
                }
                val w = if (shape > 1) width else 2 * (width * shape / 2).toInt()
                val h = if (shape > 1) 2 * (height / shape / 2).toInt() else height
                GLES20.glViewport((width - w) / 2, (height - h) / 2, w, h)
                sharp.use()
                sharp.setFloatsUniform("uZoom", floatArrayOf(1f, 1f))
                sharp.setSamplerTexIdUniform("uPicture", inputTexId, 0)
                sharp.drawAll()
                GLES20.glViewport(0, 0, width, height)
            } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e, presentationTimeUs) }
        }

        private fun blur(from: Int, zoom: FloatArray, stepX: Float, stepY: Float) {
            soft.use()
            soft.setFloatsUniform("uZoom", zoom)
            soft.setFloatsUniform("uStep", floatArrayOf(stepX, stepY))
            soft.setSamplerTexIdUniform("uPicture", from, 0)
            soft.drawAll()
        }

        override fun release() {
            super.release()
            sharp.delete()
            soft.delete()
            if (small[0] != 0) for (i in 0..1) { GlUtil.deleteFbo(smallFrame[i]); GlUtil.deleteTexture(small[i]) }
        }
    }
}
