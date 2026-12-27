package app.truecut

import android.net.Uri
import org.robolectric.Robolectric
import androidx.media3.inspector.MediaExtractorCompat
import android.os.ParcelFileDescriptor
import android.content.ContentValues
import android.content.ContentProvider
import app.truecut.edit.Area
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.CodecChoice
import app.truecut.edit.Fidelity
import app.truecut.edit.Frame
import app.truecut.edit.Lettering
import app.truecut.edit.Transition
import app.truecut.edit.Overlay
import app.truecut.edit.Motion
import app.truecut.edit.Mask
import app.truecut.edit.Filter
import app.truecut.edit.Bars
import app.truecut.edit.Anim
import app.truecut.edit.Music
import app.truecut.edit.Project
import app.truecut.edit.Tone
import app.truecut.edit.nearestKeyframe
import app.truecut.edit.plan
import app.truecut.edit.projectFromJson
import app.truecut.edit.toJson
import app.truecut.media.Exporter
import app.truecut.media.Media
import app.truecut.media.Probe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileOutputStream

/** Exports small real videos without a phone. Only the copying can be tested this way, because encoders need one. */
@RunWith(RobolectricTestRunner::class)
class CopyTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val out = File("build/copies").apply { mkdirs() }

    private fun uri(name: String) = Uri.fromFile(File("src/test/resources/$name")).toString()
    private fun read(name: String) = Probe.read(app, uri(name))

    private fun export(name: String, vararg clips: Clip): Media {
        val p = Project(1, name, clips = clips.toList())
        val plan = plan(p, CodecChoice.SAME, Fidelity.HIGH, Probe::facts)
        assertTrue(plan.pictureReasons.toString(), plan.exact)
        val file = File(out, "$name.mp4")
        runBlocking { FileOutputStream(file).use { Exporter(app).write(p, plan, it, {}) } }
        return Probe.read(app, Uri.fromFile(file).toString())
    }

    @Test fun readsTheHeaders() {
        val m = read("screen120.mp4").facts
        assertEquals(360 to 800, m.video!!.width to m.video!!.height)
        assertEquals(120f, m.video!!.fps, .5f)
        assertEquals(6, m.video!!.keyframes.size)
        assertEquals(48000, m.sound!!.rate)
    }

    @Test fun aWholeVideoComesOutTheSame() {
        val m = read("screen120.mp4").facts
        val r = export("whole", Clip(1, uri("screen120.mp4"), 0, m.length)).facts
        assertEquals(m.video!!.fps, r.video!!.fps, .1f)
        assertArrayEquals(m.video!!.keyframes, r.video!!.keyframes)
        assertEquals(m.length / 1e6, r.length / 1e6, .03)
    }

    @Test fun cutsAndJoins() {
        val k = read("screen120.mp4").facts.video!!.keyframes
        val r = export("cut", Clip(1, uri("screen120.mp4"), k[3], k[5]), Clip(2, uri("screen120.mp4"), 0, 700_000), Clip(3, uri("screen120.mp4"), k[1], k[2])).facts
        assertEquals((k[5] - k[3] + 700_000 + k[2] - k[1]) / 1e6, r.length / 1e6, .03)
        assertEquals(120f, r.video!!.fps, 1f)
    }

    @Test fun picturesOutOfOrderAndTurned() {
        val m = read("camera.mp4").facts
        assertEquals(90, m.video!!.rotation)
        val k = m.video!!.keyframes
        val start = nearestKeyframe(k, 1_000_000, 0, m.length)!!
        val r = export("camera", Clip(1, uri("camera.mp4"), start, 2_500_000, turns = 1), Clip(2, uri("camera.mp4"), 0, 800_000, turns = 1)).facts
        assertEquals(180, r.video!!.rotation)
        assertEquals("video/hevc", r.video!!.mime)
    }

    @Test fun slowerIsOnlyALongerTime() {
        val r = export("slow", Clip(1, uri("silent.mp4"), 0, read("silent.mp4").facts.length, speed = .5f)).facts
        assertEquals(30f, r.video!!.fps, .5f)
        assertEquals(2 * read("silent.mp4").facts.length / 1e6, r.length / 1e6, .05)
    }

    /** Live recordings and streams. Each file holds the first pictures of screen120.mp4. */
    @Test fun filesWithoutAnIndexAreRepaired() {
        for (name in listOf("fragments.mp4", "live.mkv", "stream.ts")) {
            val m = read(name)
            assertEquals(name, 2.0, m.facts.length / 1e6, .05)
            assertTrue(name, m.facts.video!!.keyframes.size in 4..5)
            assertEquals(name, 120f, m.facts.video!!.fps, 2f)
            val made = export("repaired", Clip(1, uri(name), nearestKeyframe(m.facts.video!!.keyframes, 500_000, 0, 2_000_000)!!, m.facts.length)).facts
            assertEquals(name, 1.5, made.length / 1e6, .05)
        }
        Probe.tidy(app, emptyList())
        assertTrue(File(app.filesDir, "repaired").list()!!.isEmpty())
    }

    /** Hands out files like the phone's gallery does. */
    class Gallery : ContentProvider() {
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(File("src/test/resources/${uri.lastPathSegment}"), ParcelFileDescriptor.MODE_READ_ONLY)
        override fun onCreate() = true
        override fun query(uri: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?) = null
        override fun getType(uri: Uri) = "video/mp4"
        override fun insert(uri: Uri, v: ContentValues?) = null
        override fun delete(uri: Uri, a: String?, b: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, a: String?, b: Array<String>?) = 0
    }

    /** Phones store a second of picture and then a second of sound, so reading one of them jumps through the file. */
    @Test fun videosFromTheGalleryAreCopiedWhole() {
        Robolectric.setupContentProvider(Gallery::class.java, "gallery")
        val u = "content://gallery/chunks.mp4"
        val m = Probe.read(app, u).facts
        for ((start, pictures) in listOf(0L to 90, m.video!!.keyframes[2] to 30)) {
            export("gallery$start", Clip(1, u, start, m.length))
            fun samples(type: String) = MediaExtractorCompat(app).run {
                setDataSource(File(out, "gallery$start.mp4").path)
                selectTrack((0 until trackCount).first { getTrackFormat(it).getString("mime")!!.startsWith(type) })
                var n = 0
                while (sampleTime >= 0) { n++; advance() }
                release()
                n
            }
            assertEquals(pictures, samples("video/"))
            assertEquals(pictures / 30f * 48000 / 1024, samples("audio/").toFloat(), 3f)
        }
    }

    @Test fun projectsFromOlderVersionsStillOpen() {
        val old = """{"id":1,"name":"x","changed":2,"clips":[{"id":1,"uri":"a","start":0,"end":5000000,"speed":1,"volume":1,"turns":0,"mirror":false,"crop":[0,0,1,1],"tone":[0.5,0,0]}],
            "captions":[{"id":2,"text":"t","start":0,"end":9,"x":0.5,"y":0.5,"size":0.1,"color":-1,"box":true}],
            "music":{"uri":"m","name":"song","length":9000000,"volume":0.5,"from":1000000,"loop":true}}"""
        val p = projectFromJson(old)
        assertEquals(Clip(1, "a", 0, 5_000_000, tone = Tone(.5f)), p.clips[0])
        assertEquals(Caption(2, "t", 0, 9, .5f, .5f, .1f), p.captions[0])
        assertEquals(listOf(Music("m", "song", 9_000_000, .5f, 1_000_000, true, 3)), p.sounds)
    }

    @Test fun projectsSurviveSaving() {
        val folder = File(app.filesDir, "p")
        val p = Project(
            7, "Ünïcode \"x\"", 5, listOf(Clip(1, "content://a", 1, 2_000_000, .25f, .5f, 3, true, Area(.1f, .2f, .3f, .4f), Tone(.1f, -.2f, .3f, .4f), Filter.CINEMA, .7f, .2f, Motion.UP, Transition.CIRCLE, 900_000, 5, 6)),
            listOf(Caption(2, "a\nb", 3, 4, .1f, .2f, .3f, 5, false, Lettering.LOBSTER, false, true, 12f, .5f, true, Anim.POP, Anim.LEFT)),
            listOf(Music("content://m", "m", 9, .7f, 2, false, 3, 10, 20, 1, 2)), Frame(9, 16, true),
            listOf(Overlay(4, "content://o", 1, 2, 3, .1f, .2f, .3f, 45f, .6f, 2, true, Area(.1f, .2f, .3f, .4f), Mask.ROUND, .7f, Anim.SPIN, Anim.FADE)), Bars.BLUR,
        )
        assertEquals(p, projectFromJson(p.toJson()))
        ProjectStore(folder).save(p)
        File(folder, "8.json").writeText("broken")
        assertEquals(listOf(p), ProjectStore(folder).list())
    }
}
