package app.truecut

import android.net.Uri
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
    }

    private object NoActions : EditorActions, ExportActions {
        override fun pickVideos() {}
        override fun pickMusic() {}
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
        error("Nothing came back")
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
        compose.onNodeWithText("Add video").assertExists()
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
        compose.runOnIdle { m.change { it.editCaption(id) { c -> c.copy(text = "My holiday") }.copy(music = Music("file:///song.mp3", "Song", 60_000_000)) } }
        shot("text")
        assertFalse(m.plan(Settings())!!.exact)
        compose.runOnIdle { m.selected = EditorModel.MUSIC }
        shot("music")
        compose.onNodeWithText("Remove").performClick()
        assertEquals(null, m.project!!.music)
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
}
