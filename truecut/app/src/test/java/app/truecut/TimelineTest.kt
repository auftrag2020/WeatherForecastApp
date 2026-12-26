package app.truecut

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.Project
import app.truecut.ui.AppTheme
import app.truecut.ui.Timeline
import app.truecut.ui.TimelineActions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val S = 1_000_000L

/** Long videos are much wider than the screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class TimelineTest {
    @get:Rule val compose = createComposeRule()
    private var time by mutableLongStateOf(0)
    private var selected by mutableStateOf<Long?>(1)
    private var end = 0L

    private fun show(length: Long) {
        end = length
        val p = Project(1, "long", clips = listOf(Clip(1, "a", 0, length), Clip(2, "b", 0, 60 * S)), captions = listOf(Caption(3, "Long text", 0, length)))
        val act = object : TimelineActions {
            override fun scrub(time: Long) {}
            override fun scrubbing(on: Boolean) {}
            override fun select(id: Long?) {}
            override fun peek(id: Long, sourceTime: Long) {}
            override fun trim(id: Long, edge: Edge, to: Long) { end = to }
            override fun times(id: Long, start: Long, end: Long, moved: Boolean) {}
            override fun transition(id: Long) {}
        }
        compose.setContent { AppTheme { Timeline(p, time, selected, { null }, { length }, false, act, Modifier.height(120.dp)) } }
    }

    private fun bounds(name: String) = compose.onNodeWithContentDescription(name).getUnclippedBoundsInRoot()

    @Test fun aLongClipReachesItsRealEnd() {
        show(600 * S)
        for (at in listOf(150, 300, 500)) {
            time = at * S
            compose.waitForIdle()
            assertTrue("$at", bounds("Clip 1").left < 0.dp && bounds("Clip 1").right > 411.dp)
        }
        time = 600 * S
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("build/shots/timeline-end.png")
        // The end is under the playhead in the middle, and the next clip starts there.
        assertEquals(205.5f, bounds("Clip 1").right.value, 1f)
        assertEquals(205.5f, bounds("End of clip 1").right.value, 1f)
        assertEquals(205.5f, bounds("Clip 2").left.value, 1f)
        selected = 3
        compose.waitForIdle()
        assertEquals(205.5f, bounds("End of text").right.value, 1f)
    }

    @Test fun zoomedInVeryFar() {
        show(3 * 3600 * S)
        time = 3 * 3600 * S
        repeat(4) {
            compose.onNodeWithContentDescription("Timeline").performTouchInput { pinch(center - Offset(20f, 0f), center - Offset(500f, 0f), center + Offset(20f, 0f), center + Offset(500f, 0f)) }
        }
        compose.waitForIdle()
        assertEquals(205.5f, bounds("Clip 1").right.value, 1f)
        time = 3600 * S
        compose.waitForIdle()
        assertTrue(bounds("Clip 1").left < 0.dp && bounds("Clip 1").right > 411.dp)
    }
}
