package app.truecut

import android.net.Uri
import app.truecut.edit.Frame
import app.truecut.media.VideoLayer
import app.truecut.media.Pictures
import app.truecut.media.Painter
import app.truecut.edit.shownSize
import app.truecut.edit.Transition
import app.truecut.edit.Pose
import app.truecut.edit.Overlay
import app.truecut.edit.Mask
import app.truecut.edit.Filter
import app.truecut.edit.Bars
import app.truecut.edit.Anim
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.onAllNodesWithText
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.Bitmap
import android.os.Looper
import android.view.TextureView
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import app.truecut.edit.Area
import app.truecut.edit.Clip
import app.truecut.edit.Lettering
import app.truecut.edit.Music
import app.truecut.edit.Project
import app.truecut.media.Exported
import app.truecut.media.Probe
import app.truecut.ui.AppTheme
import app.truecut.ui.CropScreen
import app.truecut.ui.EditorActions
import app.truecut.ui.EditorScreen
import app.truecut.ui.ExportActions
import app.truecut.ui.ExportScreen
import app.truecut.ui.HomeScreen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AppTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private val video = Uri.fromFile(File("src/test/resources/screen120.mp4"))
    private lateinit var m: EditorModel

    private class FakePreview : Preview {
        var at = 0L
        override val playing = false
        override val error: String? = null
        override fun attach(view: TextureView) {}
        override fun show(project: Project) {}
        override fun now() = at
        override fun seek(time: Long) { at = time }
        override fun peek(clip: Int, sourceTime: Long) {}
        override fun play() {}
        override fun pause() {}
        override fun scrubbing(on: Boolean) {}
        override fun release() {}
        override fun overlay(id: Long, view: TextureView?) {}
        override fun tick(time: Long) {}
        override var silent = false
    }

    private object NoActions : EditorActions, ExportActions {
        override fun pickVideos() {}
        override fun pickMusic() {}
        override fun pickOverlay() {}
        override fun record() {}
        override fun replace(uri: String) {}
        override fun export() {}
        override fun crop() {}
        override fun back() {}
        override fun start() {}
        override fun cancel() {}
        override fun change(edit: (Settings) -> Settings) {}
        override fun snapAll() {}
        override fun play() {}
        override fun share() {}
        override fun again() {}
    }

    @Before fun setUp() {
        SettingsStore.get(app).update { Settings() }
        m = EditorModel(app)
        m.add(listOf(video))
        settle { m.project != null && !m.loading }
    }

    /** Files are read in the background and come back over the main thread. */
    private fun settle(done: () -> Boolean) {
        repeat(200) { shadowOf(Looper.getMainLooper()).idle(); if (done()) return; Thread.sleep(50) }
        error("Nothing came back: ${m.note?.text} ${m.loading} ${m.missing} ${m.project?.clips}")
    }

    private fun editor() {
        compose.setContent { AppTheme { EditorScreen(m, m.settings.state.collectAsState().value, FakePreview(), NoActions) } }
    }

    private fun shot(name: String) = compose.onNode(isRoot()).captureRoboImage("build/shots/$name.png")

    @Test fun splitsLandOnCopyPoints() {
        editor()
        compose.onNodeWithText("Exact copy").assertExists()
        shot("editor")
        m.time = 1_620_000
        compose.onNodeWithText("Split").performClick()
        compose.waitForIdle()
        assertEquals(listOf(0L to 1_500_000L, 1_500_000L to m.project!!.length), m.project!!.clips.map { it.start to it.end })
        shot("split")
        compose.onNodeWithText("Cut exactly").performClick()
        compose.waitForIdle()
        assertEquals(1_620_000, m.project!!.clips[1].start)
        compose.onNodeWithText("Re-encodes").assertExists()
        m.snapAll()
        assertEquals(listOf(1_500_000L, 1_500_000L), m.project!!.clips.let { listOf(it[0].end, it[1].start) })
        assertTrue(m.plan(Settings())!!.exact)
    }

    @Test fun aCutFarFromCopyPointsStaysWhereItIs() {
        editor()
        // Copy points are half a second apart in this video, so with half speed they are a second apart in the project.
        compose.runOnIdle { m.change { it.edit(it.clips[0].id) { c -> c.copy(speed = .5f) } } }
        m.time = 1_900_000
        compose.onNodeWithText("Split").performClick()
        compose.waitForIdle()
        assertEquals(1_000_000, m.project!!.clips[0].end)
        compose.runOnIdle { m.undo(); m.time = 1_500_000 }
        compose.onNodeWithText("Split").performClick()
        compose.waitForIdle()
        assertEquals(750_000, m.project!!.clips[0].end)
        compose.onNodeWithText("Move by 0.5 s to avoid that").performClick()
        compose.waitForIdle()
        assertTrue(m.project!!.clips[0].end in listOf(500_000L, 1_000_000L))
    }

    @Test fun blackClipsNeedNoFile() {
        editor()
        val size = m.plan(Settings())!!.let { it.width to it.height }
        compose.onNodeWithText("Clip").performClick()
        compose.onNodeWithText("Black clip").performClick()
        settle { m.project!!.clips.size == 2 }
        compose.waitForIdle()
        val black = m.project!!.clips[1]
        assertTrue(black.blank && black.id == m.selected && black.length == 3_000_000L)
        // It never changes the size, and there are no coloured bars next to it.
        compose.runOnIdle { m.change { it.copy(bars = Bars.WHITE) } }
        val plan = m.plan(Settings())!!
        assertEquals(size, plan.width to plan.height)
        assertEquals(listOf("Black clips"), plan.pictureReasons)
        compose.onNodeWithText("Duration").assertExists()
        compose.onNodeWithText("Filters").assertDoesNotExist()
        shot("black")
        m.show(black.id, 60_000_000)
        assertEquals(60_000_000L, m.project!!.clips[1].length)
    }

    @Test fun aVideoCanStartWithNothingButBlack() {
        m.close()
        compose.setContent { AppTheme { HomeScreen(m, Settings()) {} } }
        compose.onNodeWithText("Start with a black clip").performClick()
        settle { m.project != null && !m.loading }
        assertEquals(1920 to 1080, m.plan(Settings())!!.let { it.width to it.height })
        m.change { it.copy(frame = Frame(9, 16)) }
        assertEquals(1080 to 1920, m.plan(Settings())!!.let { it.width to it.height })
        // A video that is added later sets the size.
        m.change { it.copy(frame = null) }
        m.add(listOf(video))
        settle { m.project!!.clips.size == 2 }
        val v = Probe.facts(video.toString())!!.video!!
        assertEquals(v.shownWidth to v.shownHeight, m.plan(Settings())!!.let { it.width to it.height })
    }

    @Test fun previewFillsTheScreen() {
        editor()
        compose.onNodeWithContentDescription("Clip 1").performClick()
        compose.onNodeWithContentDescription("Full screen").performClick()
        compose.waitForIdle()
        assertEquals(null, m.selected)
        compose.onNodeWithText("Export").assertDoesNotExist()
        compose.onNodeWithContentDescription("Timeline").assertDoesNotExist()
        compose.onNodeWithContentDescription("Preview").assertExists()
        shot("fullscreen")
        compose.onNodeWithContentDescription("Place in the video").performTouchInput { click(center) }
        assertEquals(m.project!!.length / 2f, m.time.toFloat(), m.project!!.length / 10f)
        compose.onNodeWithContentDescription("Leave full screen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Export").assertExists()
    }

    @Test fun undoAndRedo() {
        editor()
        compose.onNodeWithContentDescription("Clip 1").performClick()
        compose.onNodeWithText("Speed").performClick()
        compose.onNodeWithText("2×").performScrollTo().performClick()
        assertEquals(2f, m.project!!.clips[0].speed)
        shot("speed")
        compose.onNodeWithContentDescription("Undo").performClick()
        assertEquals(1f, m.project!!.clips[0].speed)
        compose.onNodeWithContentDescription("Redo").performClick()
        assertEquals(2f, m.project!!.clips[0].speed)
        // The steps of one slider are one step for undo.
        val id = m.project!!.clips[0].id
        m.settle()
        for (v in 1..5) m.change("volume") { it.edit(id) { c -> c.copy(volume = v / 10f) } }
        m.undo()
        assertEquals(1f, m.project!!.clips[0].volume)
    }

    @Test fun trimmingAndDeleting() {
        editor()
        compose.onNodeWithContentDescription("Clip 1").performClick()
        val before = m.project!!.length
        compose.onNodeWithContentDescription("End of clip 1").performTouchInput { swipeLeft(centerX, centerX - 300) }
        compose.waitForIdle()
        shot("trimmed")
        // The edge follows the finger: 300 pixels less the few that tell a drag from a tap.
        val perPixel = 3e6 / (411 * .45f * 3)
        assertEquals(before - 300 * perPixel, m.project!!.length.toDouble(), 70 * perPixel)
        assertTrue(m.plan(Settings())!!.exact)
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertTrue(m.project!!.clips.isEmpty())
        compose.onNodeWithText("Add videos or pictures").assertExists()
        m.undo()
        assertEquals(1, m.project!!.clips.size)
    }

    @Test fun anEdgeThatSnapsBackIsShownWhereItIs() {
        editor()
        compose.onNodeWithContentDescription("Clip 1").performClick()
        val before = compose.onNodeWithContentDescription("Clip 1").getBoundsInRoot()
        // About a tenth of a second, so the start goes back to the copy point it came from.
        compose.onNodeWithContentDescription("Start of clip 1").performTouchInput { swipeRight(centerX, centerX + 70) }
        compose.waitForIdle()
        assertEquals(0L, m.project!!.clips[0].start)
        assertEquals(before, compose.onNodeWithContentDescription("Clip 1").getBoundsInRoot())
    }

    @Test fun textAndMusic() {
        editor()
        compose.onNodeWithText("Text").performClick()
        compose.waitForIdle()
        val id = m.project!!.captions.single().id
        compose.onNodeWithText("Handwritten").performScrollTo().performClick()
        compose.onNodeWithText("Pacifico").performScrollTo().performClick()
        compose.onNodeWithText("Italic").performScrollTo().performClick()
        assertEquals(Lettering.PACIFICO to true, m.project!!.captions[0].let { it.font to it.italic })
        compose.onNodeWithText("Bold").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Turquoise").performScrollTo().performClick()
        assertEquals(0xff17c3b2.toInt(), m.project!!.captions[0].color)
        shot("text-font")
        compose.onNodeWithContentDescription("White").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Mix your own colour").performScrollTo().performClick()
        // From white, the hue alone has to give a visible colour: the middle of the rainbow is cyan.
        compose.onNodeWithContentDescription("Colour").performTouchInput { click(center) }
        compose.waitForIdle()
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(m.project!!.captions[0].color, it) }
        assertEquals(180f, hsv[0], 10f)
        assertEquals(1f, hsv[1], .01f)
        compose.onNodeWithContentDescription("Lightness").performTouchInput { click(center) }
        compose.waitForIdle()
        shot("text-color")
        compose.runOnIdle { m.undo() }
        compose.onNodeWithContentDescription("Mix your own colour").performClick()
        val before = m.project!!.captions[0].size
        compose.onNodeWithContentDescription("Text size").performTouchInput { swipeRight(centerX, right) }
        compose.waitForIdle()
        assertTrue(m.project!!.captions[0].size > .5f)
        compose.runOnIdle { m.undo() }
        assertEquals(before, m.project!!.captions[0].size)
        // Two fingers on the picture.
        compose.onNodeWithContentDescription("Preview").performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(80f, 0f), center + Offset(40f, 0f), center + Offset(80f, 0f)) }
        compose.waitForIdle()
        assertEquals(before * 2, m.project!!.captions[0].size, before * .3f)
        compose.runOnIdle { m.change { it.editCaption(id) { c -> c.copy(text = "My holiday") }.copy(sounds = listOf(Music(video.toString(), "Song", 3_000_000, id = 77))) } }
        shot("text")
        assertFalse(m.plan(Settings())!!.exact)
        compose.runOnIdle { m.selected = 77 }
        shot("music")
        compose.onNodeWithText("Remove").performClick()
        assertTrue(m.project!!.sounds.isEmpty())
    }

    @Test fun failuresCanBeCopied() {
        val details = ExportService.details(app, m.project!!, IllegalStateException("Broken", java.io.IOException("No access to content://media/1 here")))
        assertTrue(details, "120" in details && "No access to [file] here" in details && "content://" !in details)
        compose.setContent { AppTheme { ExportScreen(m.project!!, m.plan(Settings())!!, Settings(), ExportState.Failed("Broken", details), Probe::facts, NoActions) } }
        compose.onNodeWithText("Copy error details").performScrollTo().performClick()
        assertEquals(details, app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text)
        shot("failed")
    }

    @Test fun aspectRatio() {
        editor()
        compose.onNodeWithText("Aspect ratio").performScrollTo().performClick()
        compose.onNodeWithText("16:9").performClick()
        compose.onNodeWithText("Video size: 1422 × 800").assertExists()
        shot("frame-whole")
        compose.onNodeWithText("Fill, cut off edges").performClick()
        compose.onNodeWithText("Video size: 360 × 202").assertExists()
        shot("frame-fill")
        assertEquals(listOf("Aspect ratio"), m.plan(Settings())!!.pictureReasons)
        compose.onNodeWithText("Original").performClick()
        assertTrue(m.plan(Settings())!!.exact)
    }

    @Test fun cropScreen() {
        var saved: Clip? = null
        val c = m.project!!.clips[0]
        compose.setContent { AppTheme { CropScreen(c, Probe.facts(c.uri)!!.video!!, null, {}) { saved = it } } }
        compose.onNodeWithText("1:1").performClick()
        compose.onNodeWithText("360 × 360").assertExists()
        shot("crop")
        compose.onNodeWithContentDescription("Turn right").performClick()
        compose.onNodeWithContentDescription("Mirror").performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(3, saved!!.turns)
        assertTrue(saved!!.mirror)
        compose.onNodeWithText("Reset").performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(Area.ALL, saved!!.crop)
    }

    @Test fun exportScreens() {
        val state = kotlinx.coroutines.flow.MutableStateFlow<ExportState>(ExportState.Idle)
        compose.setContent { AppTheme { ExportScreen(m.project!!, m.plan(Settings())!!, Settings(), state.collectAsState().value, Probe::facts, NoActions) } }
        shot("export-exact")
        compose.runOnIdle { m.change { it.edit(it.clips[0].id) { c -> c.copy(crop = Area(0f, 0f, 1f, .5f)) } } }
        shot("export-encode")
        state.value = ExportState.Running(.42f)
        shot("export-running")
        state.value = ExportState.Done(Exported(video, m.plan(Settings())!!, Probe.facts(video.toString())!!))
        compose.onNodeWithText("Ready, but not as planned").assertExists()
        compose.runOnIdle { m.undo() }
        state.value = ExportState.Done(Exported(video, m.plan(Settings())!!, Probe.facts(video.toString())!!))
        compose.onNodeWithText("Your video is ready").assertExists()
        shot("export-done")
    }

    @Test fun homeScreen() {
        m.close()
        settle { m.projects.isNotEmpty() }
        compose.setContent { AppTheme { HomeScreen(m, Settings()) {} } }
        shot("home")
        compose.onNodeWithText("screen120").performClick()
        assertEquals(1, m.project!!.clips.size)
    }

    /** Red, green, blue and yellow quarters, twice as wide as high. */
    private fun picture(): String {
        val b = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        listOf(0xffff0000, 0xff00ff00, 0xff0000ff, 0xffffff00).forEachIndexed { i, color ->
            c.drawRect(i % 2 * 200f, i / 2 * 100f, i % 2 * 200f + 200, i / 2 * 100f + 100, Paint().apply { this.color = color.toInt() })
        }
        return Pictures.save(app, b, true).also { Probe.read(app, it) }
    }

    @Test fun picturesAsClipsAndOverlays() {
        val picture = Uri.parse(picture())
        m.add(listOf(picture))
        settle { m.project!!.clips.size == 2 }
        assertEquals(3_000_000, m.project!!.clips[1].length)
        editor()
        compose.onNodeWithText("Duration").performClick()
        compose.onNodeWithText("10 s").performScrollTo().performClick()
        assertEquals(10_000_000, m.project!!.clips[1].length)
        shot("picture")
        compose.onNodeWithText("Filters").performScrollTo().performClick()
        compose.onNodeWithText("Sepia").performScrollTo().performClick()
        assertEquals(Filter.SEPIA, m.project!!.clips[1].filter)
        compose.runOnIdle { m.selected = null }
        compose.onNodeWithContentDescription("Transition to clip 2").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Dissolve").performClick()
        assertEquals(Transition.DISSOLVE, m.project!!.clips[1].enter)
        shot("transition")

        compose.runOnIdle { m.selected = null; m.time = 500_000; m.addOverlay(picture) }
        settle { m.overlay != null || m.note != null }
        assertEquals(null, m.note?.text)
        compose.waitForIdle()
        val o = m.overlay!!
        assertEquals(500_000L to 3_500_000L, o.start to o.end)
        assertEquals(.5f, o.size)
        // A hand's movement on the picture moves it, and the middle holds it on the way.
        compose.onNodeWithContentDescription("Preview").performTouchInput { swipeDown(centerY, centerY + 200) }
        compose.waitForIdle()
        assertEquals(.5f, m.overlay!!.x)
        assertTrue(m.overlay!!.y > .55f)
        compose.onNodeWithText("Shape").performScrollTo().performClick()
        compose.onNodeWithText("Oval").performClick()
        compose.onNodeWithText("Animation").performScrollTo().performClick()
        compose.onAllNodesWithText("Pop")[0].performClick()
        assertEquals(Mask.CIRCLE to Anim.POP, m.overlay!!.let { it.mask to it.enter })
        Thread.sleep(500)
        compose.runOnIdle { m.change { it.editOverlay(o.id) { v -> v.copy(angle = 20f) } } }
        shot("overlay")
        // Along the timeline
        compose.onNodeWithContentDescription("End of overlay").performTouchInput { swipeLeft(centerX, centerX - 60) }
        compose.waitForIdle()
        assertTrue(m.overlay!!.end < 3_500_000 && m.overlay!!.start == 500_000L)
        compose.onNodeWithText("Copy").performScrollTo().performClick()
        assertEquals(2, m.project!!.overlays.size)
        assertTrue(m.plan(Settings())!!.pictureReasons.containsAll(listOf("Pictures", "Transitions", "Overlays")))
    }

    @Test fun stickersAndTextAnimations() {
        editor()
        compose.onNodeWithText("Stickers").performScrollTo().performClick()
        compose.onNodeWithText("🔥").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("🔥", m.caption!!.text)
        compose.onNodeWithText("Animation").performClick()
        compose.onNodeWithText("Typewriter").performScrollTo().performClick()
        assertEquals(Anim.TYPE, m.caption!!.enter)
        compose.runOnIdle { m.change { it.editCaption(m.selected!!) { c -> c.copy(text = "Hello", outline = true, angle = -15f, size = .2f) } } }
        shot("text-animation")
        // Turned things are found where they are seen, and move the same way as the finger.
        val x = m.caption!!.x
        compose.onNodeWithContentDescription("Preview").performTouchInput { swipeRight(centerX, centerX + 100) }
        compose.waitForIdle()
        assertTrue(m.caption!!.x > x)
    }

    @Test fun timesOfSoundsAndVideoOverlays() {
        val u = video.toString()
        val length = Probe.facts(u)!!.length
        m.change { it.copy(sounds = listOf(Music(u, "s", length, id = 50, loop = false, start = 1_000_000)), overlays = listOf(Overlay(51, u, 500_000, 2_000_000, from = 200_000))) }
        m.soundTimes(50, 1_500_000, m.project!!.length, false)
        assertEquals(1_500_000L to 500_000L, m.project!!.sounds[0].let { it.start to it.from })
        m.soundTimes(50, 500_000, 1_000_000, true)
        assertEquals(500_000L to 500_000L, m.project!!.sounds[0].let { it.start to it.from })
        // There is no picture before the first one, so the start can only go back as far as the video has some.
        m.overlayTimes(51, 0, 2_000_000, false)
        assertEquals(Triple(300_000L, 0L, 2_000_000L), m.project!!.overlays[0].let { Triple(it.start, it.from, it.end) })
        m.overlayTimes(51, 1_000_000, 2_700_000, true)
        assertEquals(Triple(1_000_000L, 0L, 2_700_000L), m.project!!.overlays[0].let { Triple(it.start, it.from, it.end) })
    }

    /** The export asks OpenGL for the same points that the preview draws. */
    @Test fun videosAreTurnedLikePictures() {
        val uri = picture()
        val stored = Pictures.load(uri)
        val painter = Painter(app, 50_000_000)
        for (turns in 0..3) for (mirror in listOf(false, true)) {
            val o = Overlay(1, uri, 0, 1, size = 1f, turns = turns, mirror = mirror, crop = Area(.1f, .2f, .9f, .7f))
            val (w, h) = shownSize(o, Probe.facts(uri)!!.video!!)
            val made = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            painter.load(o, w.toFloat())
            painter.draw(Canvas(made), o, Pose.REST, w.toFloat(), h.toFloat())
            for (u in listOf(.1f, .4f, .8f)) for (v in listOf(.15f, .5f, .9f)) {
                val (x, y) = VideoLayer.stored(o, 0, u, v)
                assertEquals("$turns $mirror $u $v", Integer.toHexString(stored.getPixel((x * 400).toInt(), (y * 200).toInt())), Integer.toHexString(made.getPixel((u * w).toInt(), (v * h).toInt())))
            }
        }
        // A video that players turn by a quarter: its top left is stored at the bottom left.
        assertEquals(0f to 1f, VideoLayer.stored(Overlay(1, uri, 0, 1), 90, 0f, 0f))
    }

    @Test fun allTransitions() {
        val uri = picture()
        val p = Project(1, "", clips = listOf(Clip(1, uri, 0, 1_000_000), Clip(2, uri, 0, 1_000_000)), bars = Bars.BLUR)
        val painter = Painter(app, 100_000_000)
        val sheet = Bitmap.createBitmap(400 * 3, 200 * Transition.entries.size, Bitmap.Config.ARGB_8888)
        val all = Canvas(sheet).apply { drawColor(0xff202020.toInt()) }
        Transition.entries.forEachIndexed { row, t ->
            val q = p.edit(2) { it.copy(enter = t, enterTime = 800_000) }
            listOf(900_000L, 1_200_000L, 1_500_000L).forEachIndexed { col, time ->
                val b = Bitmap.createBitmap(396, 196, Bitmap.Config.ARGB_8888)
                val drawn = painter.overClips(q, time)
                assertEquals("$t $time", t != Transition.NONE && (if (t.frozen) time in 1_000_000..1_800_000 else time in 600_000..1_400_000), drawn != null)
                if (drawn != null) painter.drawOverClips(Canvas(b), q, time, 396f, 196f) { painter.loadLast(q, it, 396, 196) }
                all.drawBitmap(b, col * 400f, row * 200f, null)
            }
        }
        File("build/shots/transitions.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
