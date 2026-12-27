package app.truecut

import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlin.math.abs
import java.nio.ByteOrder
import app.truecut.media.Pictures
import app.truecut.edit.canvas
import app.truecut.edit.Transition
import app.truecut.edit.Overlay
import app.truecut.edit.Motion
import app.truecut.edit.Mask
import app.truecut.edit.Filter
import app.truecut.edit.Bars
import app.truecut.edit.Anim
import android.media.MediaFormat
import android.media.MediaExtractor
import android.media.MediaCodec
import android.graphics.Paint
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Bitmap
import androidx.media3.common.util.GlUtil
import androidx.test.platform.app.InstrumentationRegistry
import app.truecut.edit.Area
import app.truecut.Settings
import android.media.MediaMuxer
import android.util.Log
import app.truecut.media.Heard
import app.truecut.media.Renderer
import java.nio.ByteBuffer
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.CodecChoice
import app.truecut.edit.Fidelity
import app.truecut.edit.Frame
import app.truecut.edit.MediaFacts
import app.truecut.edit.Music
import app.truecut.edit.Project
import app.truecut.edit.Tone
import app.truecut.edit.Way
import app.truecut.edit.plan
import app.truecut.media.Exporter
import app.truecut.media.Probe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/** Exports that need the encoders of a real or emulated phone. The results stay in files/results to be looked at. */
class ExportTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val out = File(app.filesDir, "results").apply { mkdirs() }

    private fun uri(name: String): String {
        val file = File(app.filesDir, name)
        if (!file.exists()) InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { from -> file.outputStream().use { from.copyTo(it) } }
        return Uri.fromFile(file).toString().also { Probe.read(app, it) }
    }

    private fun export(name: String, p: Project, picture: Way, sound: Way, codec: CodecChoice = CodecChoice.SAME): MediaFacts {
        val plan = plan(p, codec, Fidelity.HIGH, Probe::facts)
        assertEquals(picture, plan.picture)
        assertEquals(sound, plan.sound)
        val file = File(out, "$name.mp4")
        runBlocking { FileOutputStream(file).use { Exporter(app).write(p, plan, it, {}) } }
        val made = Probe.read(app, Uri.fromFile(file).toString()).facts
        assertEquals(plan.width to plan.height, made.video!!.shownWidth to made.video!!.shownHeight)
        assertEquals(p.length / 1e6, made.length / 1e6, .1)
        assertEquals(sound != Way.NONE, made.sound != null)
        return made
    }

    @Test fun exactCutKeeps120() {
        val made = export("trim", Project(1, "", clips = listOf(Clip(1, uri("screen120.mp4"), 300_000, 1_800_000))), Way.ENCODE, Way.COPY)
        assertEquals(120f, made.video!!.fps, 1f)
    }

    @Test fun textAndColoursOnTwoClips() {
        val u = uri("screen120.mp4")
        val p = Project(
            2, "", clips = listOf(Clip(1, u, 0, 1_000_000), Clip(2, u, 2_000_000, 3_000_000, tone = Tone(.2f, .3f, -1f))),
            captions = listOf(Caption(3, "Hello", 1_500_000, 2_000_000, .5f, .25f, .15f)),
        )
        assertEquals(120f, export("text", p, Way.ENCODE, Way.COPY).video!!.fps, 1f)
    }

    @Test fun fasterKeepsTheRate() {
        val made = export("fast", Project(3, "", clips = listOf(Clip(1, uri("screen120.mp4"), 0, 3_000_000, speed = 2f))), Way.ENCODE, Way.ENCODE)
        assertEquals(120f, made.video!!.fps, 6f)
    }

    @Test fun cropTurnAndMirror() {
        val v = uri("camera.mp4")
        export("crop", Project(4, "", clips = listOf(Clip(1, v, 0, 1_000_000, turns = 1, mirror = true, crop = Area(0f, 0f, .5f, 1f)))), Way.ENCODE, Way.COPY, CodecChoice.H264)
    }

    @Test fun differentClipsTogether() {
        val p = Project(5, "", clips = listOf(Clip(1, uri("camera.mp4"), 0, 1_000_000), Clip(2, uri("screen120.mp4"), 0, 1_000_000), Clip(3, uri("silent.mp4"), 0, 1_000_000)))
        export("mixed", p, Way.ENCODE, Way.ENCODE)
    }

    @Test fun hdrBeforeNormalColours() {
        // Emulated phones can't do this.
        assumeTrue(GlUtil.isYuvTargetExtensionSupported())
        val clips = listOf("hdr.mp4", "camera.mp4").mapIndexed { i, f -> Clip(i + 1L, uri(f), 0, 1_000_000) }
        assertEquals(false, export("hdr", Project(10, "", clips = clips), Way.ENCODE, Way.ENCODE).video!!.hdr)
    }

    /** Surround sound, a turned video and a file without an index. */
    @Test fun clipsThatHardlyFitTogether() {
        val clips = listOf("surround.mp4", "camera.mp4", "stream.ts").mapIndexed { i, f -> Clip(i + 1L, uri(f), 0, 1_000_000) }
        val made = export("odd", Project(7, "", clips = clips), Way.ENCODE, Way.ENCODE)
        assertEquals(2, made.sound!!.channels)
    }

    @Test fun anotherAspectRatio() {
        val clips = listOf(Clip(1, uri("surround.mp4"), 0, 1_000_000))
        val whole = export("whole", Project(8, "", clips = clips, frame = Frame(1, 1)), Way.ENCODE, Way.COPY)
        assertEquals(320 to 320, whole.video!!.let { it.shownWidth to it.shownHeight })
        val filled = export("filled", Project(9, "", clips = clips, frame = Frame(1, 1, true)), Way.ENCODE, Way.COPY)
        assertEquals(180 to 180, filled.video!!.let { it.shownWidth to it.shownHeight })
    }

    @Test fun musicLeavesThePictureAlone() {
        val p = Project(
            6, "", clips = listOf(Clip(1, uri("screen120.mp4"), 0, 1_000_000, volume = 0f), Clip(2, uri("screen120.mp4"), 1_000_000, 3_000_000, volume = .5f)),
            sounds = listOf(Music(uri("camera.mp4"), "m", 1_000_000, .5f)),
        )
        val made = export("music", p, Way.COPY, Way.ENCODE)
        assertEquals(120f, made.video!!.fps, .5f)
        assertTrue(made.sound!!.bitrate > 0)
    }

    // Pictures, overlays and effects

    /** Red, green, blue and yellow quarters. */
    private fun quarters(w: Int, h: Int): String {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        listOf(0xffd02020, 0xff20b020, 0xff3030d0, 0xffd0d020).forEachIndexed { i, color ->
            c.drawRect(i % 2 * w / 2f, i / 2 * h / 2f, i % 2 * w / 2f + w / 2f, i / 2 * h / 2f + h / 2f, Paint().apply { this.color = color.toInt() })
        }
        return Pictures.save(app, b, true).also { Probe.read(app, it) }
    }

    private fun frame(name: String, time: Long) = Pictures.frame(app, Uri.fromFile(File(out, "$name.mp4")).toString(), time)!!

    private fun assertColor(name: String, want: Long, b: Bitmap, x: Float, y: Float, room: Int = 30) {
        val p = b.getPixel((x * b.width).toInt(), (y * b.height).toInt())
        val far = listOf(Color.red(p) - (want shr 16 and 255).toInt(), Color.green(p) - (want shr 8 and 255).toInt(), Color.blue(p) - (want and 255).toInt()).maxOf { abs(it) }
        assertTrue("$name at $x $y: ${Integer.toHexString(p)} instead of ${want.toString(16)}", far <= room)
    }

    private val red = 0xd02020L
    private val green = 0x20b020L
    private val blue = 0x3030d0L
    private val yellow = 0xd0d020L

    @Test fun picturesBetweenVideos() {
        val u = uri("camera.mp4")
        val p = Project(20, "", clips = listOf(Clip(1, u, 0, 1_000_000), Clip(2, quarters(640, 480), 0, 1_500_000), Clip(3, u, 1_000_000, 2_000_000)))
        export("pictures", p, Way.ENCODE, Way.ENCODE)
        val b = frame("pictures", 1_700_000)
        // Shown whole in the middle, with black next to it if the shapes differ.
        val (w, h) = canvas(p, Probe::facts)
        val s = minOf(w / 640f, h / 480f)
        val dx = 640 * s / w / 4
        val dy = 480 * s / h / 4
        assertColor("top left", red, b, .5f - dx, .5f - dy)
        assertColor("top right", green, b, .5f + dx, .5f - dy)
        assertColor("bottom left", blue, b, .5f - dx, .5f + dy)
        assertColor("bottom right", yellow, b, .5f + dx, .5f + dy)
    }

    /** The preview of a video overlay is made by Android and the export by OpenGL. A picture overlay is drawn by the same code in both, so the two have to match. */
    @Test fun videoOverlaysLieWherePicturesDo() {
        val picture = quarters(320, 240)
        export("quarters", Project(21, "", clips = listOf(Clip(1, picture, 0, 2_000_000))), Way.ENCODE, Way.NONE)
        val film = Uri.fromFile(File(out, "quarters.mp4").copyTo(File(app.filesDir, "quarters.mp4"), true)).toString()
        Probe.read(app, film)
        val grey = Pictures.save(app, Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff808080.toInt()) }, true).also { Probe.read(app, it) }
        fun over(u: String, n: Int) = when (n) {
            0 -> Overlay(5, u, 200_000, 1_500_000, x = .4f, y = .6f, size = .5f, angle = 30f)
            1 -> Overlay(5, u, 200_000, 1_500_000, x = .5f, y = .5f, size = .6f, turns = 1, mirror = true, crop = Area(.1f, .2f, .9f, 1f), mask = Mask.CIRCLE)
            else -> Overlay(5, u, 200_000, 1_500_000, x = .7f, y = .3f, size = .4f, opacity = .5f, mask = Mask.ROUND, enter = Anim.ZOOM)
        }
        for (n in 0..2) {
            for ((name, u) in listOf("a" to picture, "b" to film)) export("over$n$name", Project(22, "", clips = listOf(Clip(1, grey, 0, 2_000_000)), overlays = listOf(over(u, n))), Way.ENCODE, Way.NONE)
            for (time in listOf(100_000L, 400_000L, 1_000_000L, 1_800_000L)) {
                val a = frame("over${n}a", time)
                val b = frame("over${n}b", time)
                var different = 0
                for (y in 0 until a.height step 4) for (x in 0 until a.width step 4) {
                    val p = a.getPixel(x, y)
                    val q = b.getPixel(x, y)
                    if (maxOf(abs(Color.red(p) - Color.red(q)), abs(Color.green(p) - Color.green(q)), abs(Color.blue(p) - Color.blue(q))) > 40) different++
                }
                // Only along the edges.
                assertTrue("$n at $time: $different", different < a.width * a.height / 16 / 50)
                if (time == 100_000L || time == 1_800_000L) assertColor("$n at $time", 0x808080, b, .5f, .5f)
            }
        }
    }

    @Test fun movingOverlayWithSound() {
        val u = uri("screen120.mp4")
        val p = Project(23, "", clips = listOf(Clip(1, uri("camera.mp4"), 0, 2_000_000)), overlays = listOf(Overlay(2, u, 500_000, 1_500_000, from = 700_000, size = .3f)), captions = listOf(Caption(3, "Top", 0, 2_000_000)))
        val made = export("film-over", p, Way.ENCODE, Way.ENCODE)
        assertEquals(Probe.facts(uri("camera.mp4"))!!.video!!.fps, made.video!!.fps, 1f)
    }

    @Test fun transitionsAndBlurredBars() {
        val a = quarters(640, 480)
        val b = quarters(480, 480)
        for (t in listOf(Transition.DISSOLVE, Transition.BLACK, Transition.SLIDE_LEFT)) {
            val p = Project(24, "", clips = listOf(Clip(1, a, 0, 1_000_000), Clip(2, b, 0, 1_000_000, enter = t, enterTime = 600_000, motion = Motion.IN)), bars = Bars.BLUR)
            export("transition-$t", p, Way.ENCODE, Way.NONE)
        }
        // Both clips show the same colours, so they must not change on the way.
        assertColor("half transparent", yellow, frame("transition-DISSOLVE", 1_300_000), .7f, .75f, 20)
        val black = frame("transition-BLACK", 1_010_000)
        assertColor("black", 0, black, .3f, .3f, 40)
        // The bars next to the square picture have its colours.
        val late = frame("transition-SLIDE_LEFT", 1_900_000)
        val p = late.getPixel(10, 60)
        assertTrue(Integer.toHexString(p), Color.red(p) > 120 && Color.green(p) < 110)
        assertColor("sharp part", yellow, late, .65f, .75f)
        val bars = Project(25, "", clips = listOf(Clip(1, a, 0, 500_000), Clip(2, b, 0, 500_000)), bars = Bars.PINK)
        export("bars", bars, Way.ENCODE, Way.NONE)
        assertColor("pink", 0xffc2d9, frame("bars", 800_000), .04f, .5f)
    }

    @Test fun looksAndTextAnimations() {
        val p = Project(
            26, "", clips = listOf(Clip(1, quarters(640, 480), 0, 2_000_000, filter = Filter.MONO, vignette = .8f)),
            captions = listOf(Caption(2, "Typing this", 0, 2_000_000, .5f, .5f, .15f, outline = true, enter = Anim.TYPE, leave = Anim.SPIN, angle = 10f, box = false), Caption(3, "🔥", 0, 2_000_000, .2f, .2f, .3f, box = false, opacity = .5f)),
        )
        export("looks", p, Way.ENCODE, Way.NONE)
        val c = frame("looks", 900_000).getPixel(400, 100)
        assertTrue(Integer.toHexString(c), abs(Color.red(c) - Color.green(c)) < 12 && abs(Color.green(c) - Color.blue(c)) < 12)
    }

    /** Fading, repeating and starting later, measured in the finished file. */
    @Test fun severalSounds() {
        val music = uri("camera.mp4")
        val p = Project(
            27, "", clips = listOf(Clip(1, quarters(320, 240), 0, 4_000_000)),
            sounds = listOf(Music(music, "a", 500_000, 1f, loop = true, id = 5, start = 1_000_000, fadeIn = 2_000_000, fadeOut = 500_000)),
        )
        export("sounds", p, Way.ENCODE, Way.ENCODE)
        val loud = loudness(File(out, "sounds.mp4"), 8)
        assertTrue(loud.toString(), loud[0] < 20 && loud[1] < 20 && loud[2] < loud[4] && loud[4] > 100)
    }

    /** A file as phones record it: written by Android itself, with sound that starts later than the picture. */
    private fun recorded(late: Long): String {
        val file = File(app.filesDir, "recorded$late.mp4")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        uri("screen120.mp4")
        val parts = listOf("video/", "audio/").map { type ->
            val e = MediaExtractor().apply { setDataSource(File(app.filesDir, "screen120.mp4").path) }
            val i = (0 until e.trackCount).first { e.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith(type) }
            e.selectTrack(i)
            e to muxer.addTrack(e.getTrackFormat(i))
        }
        muxer.start()
        val data = ByteBuffer.allocate(1 shl 20)
        parts.forEachIndexed { n, (e, track) ->
            while (true) {
                val size = e.readSampleData(data, 0)
                if (size < 0) break
                muxer.writeSampleData(track, data, MediaCodec.BufferInfo().apply { set(0, size, maxOf(0, e.sampleTime) + n * late, if (e.sampleFlags and 1 != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0) })
                e.advance()
            }
            e.release()
        }
        muxer.stop()
        muxer.release()
        return Uri.fromFile(file).toString().also { Probe.read(app, it) }
    }

    /** Every way that sound takes into the finished video, measured there. */
    @Test fun soundIsAlwaysHeard() {
        val found = StringBuilder()
        val still = quarters(320, 240)
        for ((u, kinds) in listOf(
            uri("screen120.mp4") to listOf("still first", "still last", "overlay", "music", "all"),
            recorded(40_000) to listOf("whole", "cut", "two", "quiet", "all"),
            uri("opus.mp4") to listOf("whole", "cut"),
        )) {
            val name = u.substringAfterLast('/').substringBefore('.')
            val end = Probe.facts(u)!!.length
            val c = Clip(1, u, 0, end)
            val all = mapOf(
                "whole" to Project(1, "", clips = listOf(c)),
                "cut" to Project(1, "", clips = listOf(c.copy(start = end / 3))),
                "two" to Project(1, "", clips = listOf(c.copy(end = end / 2), c.copy(id = 2, start = end / 2))),
                "quiet" to Project(1, "", clips = listOf(c.copy(volume = .5f))),
                "slow" to Project(1, "", clips = listOf(c.copy(speed = .5f))),
                "fast" to Project(1, "", clips = listOf(c.copy(speed = 2f))),
                "fade" to Project(1, "", clips = listOf(c.copy(fadeIn = 300_000, fadeOut = 300_000))),
                "still first" to Project(1, "", clips = listOf(Clip(2, still, 0, 1_000_000), c)),
                "still last" to Project(1, "", clips = listOf(c, Clip(2, still, 0, 1_000_000))),
                "overlay" to Project(1, "", clips = listOf(Clip(2, still, 0, end)), overlays = listOf(Overlay(3, u, 0, end))),
                "music" to Project(1, "", clips = listOf(Clip(2, still, 0, end)), sounds = listOf(Music(u, "", end, id = 3))),
                "all" to Project(1, "", clips = listOf(c, Clip(2, still, 0, 1_000_000)), overlays = listOf(Overlay(3, u, 300_000, end)), sounds = listOf(Music(u, "", end, id = 4))),
            )
            for ((what, p) in all.filter { it.key in kinds }) {
                val plan = plan(p, CodecChoice.SAME, Fidelity.HIGH, Probe::facts)
                val file = File(out, "sound.mp4")
                val result = try {
                    // The picture doesn't matter here and would take long.
                    val exact = p.clips.all { Probe.facts(it.uri)!!.video!!.copies && !Probe.facts(it.uri)!!.video!!.still }
                    if (plan.sound == Way.COPY || exact) runBlocking { FileOutputStream(file).use { Exporter(app).write(p, if (plan.picture == Way.COPY) plan else plan.copy(picture = Way.COPY), it, {}) } }
                    else runBlocking { Renderer(app, p, plan).sound(file) {} }
                    loudness(file, 4).toString()
                } catch (e: Exception) { "$e" }
                found.append("$name $what ${plan.sound} $result\n")
                Log.i("SOUND", "$name $what ${plan.sound} $result")
            }
        }
        assertTrue(found.toString(), "Exception" !in found)
    }

    /** From the gallery like in the app, not from a file. Such videos lost their sound or could not be exported at all. */
    @Test fun galleryVideosAreCopiedWhole() {
        uri("chunks.mp4")
        val (u, to) = Library.create(app, "chunks")
        ParcelFileDescriptor.AutoCloseOutputStream(to).use { o -> File(app.filesDir, "chunks.mp4").inputStream().use { it.copyTo(o) } }
        Library.publish(app, u)
        try {
            val m = Probe.read(app, u.toString()).facts
            // With a text the picture is encoded, and the sound still copied.
            val text = Project(1, "", clips = listOf(Clip(1, u.toString(), 500_000, m.length)), captions = listOf(Caption(2, "Hello", 0, 1_000_000)))
            val encoded = runBlocking { Exporter(app).export(text, Settings()) {} }
            app.contentResolver.delete(encoded.uri, null, null)
            assertEquals(Way.ENCODE to Heard.YES, encoded.plan.picture to encoded.hearing)
            assertEquals((m.length - 500_000) / 1e6, encoded.facts.length / 1e6, .1)
            for (start in listOf(0L, 1_000_000L)) {
                val done = runBlocking { Exporter(app).export(Project(1, "", clips = listOf(Clip(1, u.toString(), start, m.length))), Settings()) {} }
                val file = File(out, "gallery.mp4")
                app.contentResolver.openInputStream(done.uri)!!.use { i -> file.outputStream().use { i.copyTo(it) } }
                app.contentResolver.delete(done.uri, null, null)
                assertEquals(Heard.YES, done.hearing)
                assertEquals(Way.COPY to Way.COPY, done.plan.picture to done.plan.sound)
                assertEquals((m.length - start) / 1e6, done.facts.length / 1e6, .1)
                val loud = loudness(file, 6)
                Log.i("SOUND", "gallery $start $loud")
                assertTrue(loud.toString(), loud.all { it > 1000 })
            }
        } finally { app.contentResolver.delete(u, null, null) }
    }

    /** Black before and after a video, next to which nothing else is seen, not even with white bars. */
    @Test fun blackClipsAreBlack() {
        val u = uri("camera.mp4")
        val black = Pictures.black(app).also { Probe.read(app, it) }
        val p = Project(1, "", clips = listOf(Clip(1, black, 0, 1_000_000), Clip(2, u, 0, 1_000_000), Clip(3, black, 0, 1_000_000)), bars = Bars.WHITE)
        val file = File(out, "black.mp4")
        runBlocking { FileOutputStream(file).use { Exporter(app).write(p, plan(p, CodecChoice.SAME, Fidelity.HIGH, Probe::facts), it, {}) } }
        val r = android.media.MediaMetadataRetriever().apply { setDataSource(file.path) }
        fun brightest(t: Long) = r.getFrameAtTime(t, android.media.MediaMetadataRetriever.OPTION_CLOSEST)!!.let { b ->
            (0 until 10).maxOf { x -> (0 until 10).maxOf { y -> b.getPixel(b.width * x / 10, b.height * y / 10).let { maxOf(it shr 16 and 255, it shr 8 and 255, it and 255) } } }
        }
        val seen = listOf(500_000L, 1_500_000L, 2_500_000L).map(::brightest)
        assertTrue(seen.toString(), seen[0] < 12 && seen[1] > 60 && seen[2] < 12)
        assertEquals(0, loudness(file, 6)[0])
    }

    /** Media3 reads the start of Opus sound in MP4 files wrongly, which the app has to put right. */
    @Test fun opusIsCompleteFromTheStart() {
        val u = uri("opus.mp4")
        val p = Project(1, "", clips = listOf(Clip(1, u, 0, Probe.facts(u)!!.length)))
        val file = File(out, "opus.mp4")
        runBlocking { Renderer(app, p, plan(p, CodecChoice.SAME, Fidelity.HIGH, Probe::facts)).sound(file) {} }
        val loud = loudness(file, 30)
        assertTrue(loud.toString(), loud.all { it > 1500 })
    }

    /** The phone hears the finished videos itself, whatever sound the originals have. */
    @Test fun exportsAreListenedTo() {
        for ((name, expected) in listOf("opus.mp4" to Heard.YES, "twosounds.mp4" to Heard.YES, "hushed.mp4" to Heard.SOURCE_SILENT)) {
            val u = uri(name)
            val done = runBlocking { Exporter(app).export(Project(1, "", clips = listOf(Clip(1, u, 0, Probe.facts(u)!!.length))), Settings()) {} }
            app.contentResolver.delete(done.uri, null, null)
            Log.i("SOUND", "$name ${done.plan.picture} ${done.plan.sound} ${done.facts.sound?.mime} ${done.hearing}")
            assertEquals(name, expected, done.hearing)
            assertEquals(MediaFormat.MIMETYPE_AUDIO_AAC, done.facts.sound!!.mime)
        }
    }

    /** The mean loudness of equal parts of a file. */
    private fun loudness(file: File, parts: Int): List<Int> {
        val e = MediaExtractor().apply { setDataSource(file.path) }
        val track = (0 until e.trackCount).first { e.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        e.selectTrack(track)
        val format = e.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply { configure(format, null, null, 0); start() }
        val length = format.getLong(MediaFormat.KEY_DURATION)
        val sums = LongArray(parts)
        val counts = LongArray(parts)
        val info = MediaCodec.BufferInfo()
        while (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) {
            val i = codec.dequeueInputBuffer(0)
            if (i >= 0) {
                val n = e.readSampleData(codec.getInputBuffer(i)!!, 0)
                codec.queueInputBuffer(i, 0, maxOf(n, 0), maxOf(0, e.sampleTime), if (n < 0) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                e.advance()
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o < 0) continue
            val data = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
            val part = (info.presentationTimeUs * parts / length).toInt().coerceIn(0, parts - 1)
            while (data.hasRemaining()) { sums[part] += abs(data.get().toInt()).toLong(); counts[part]++ }
            codec.releaseOutputBuffer(o, false)
        }
        codec.release()
        e.release()
        return sums.indices.map { (sums[it] / maxOf(1, counts[it])).toInt() }
    }
}
