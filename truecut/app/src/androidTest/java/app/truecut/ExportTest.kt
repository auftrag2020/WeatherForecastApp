package app.truecut

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import app.truecut.edit.Area
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.CodecChoice
import app.truecut.edit.Fidelity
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

    @Test fun musicLeavesThePictureAlone() {
        val p = Project(
            6, "", clips = listOf(Clip(1, uri("screen120.mp4"), 0, 1_000_000, volume = 0f), Clip(2, uri("screen120.mp4"), 1_000_000, 3_000_000, volume = .5f)),
            music = Music(uri("camera.mp4"), "m", 1_000_000, .5f),
        )
        val made = export("music", p, Way.COPY, Way.ENCODE)
        assertEquals(120f, made.video!!.fps, .5f)
        assertTrue(made.sound!!.bitrate > 0)
    }
}
