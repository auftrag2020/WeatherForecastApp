package app.orbrec

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.net.toUri
import app.orbrec.ui.Actions
import app.orbrec.ui.AppTheme
import app.orbrec.ui.MainScreen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AppTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private val store get() = SettingsStore.get(app)

    @Before fun reset() {
        Status.flow.value = State.Idle
        store.update { Settings() }
    }

    private inner class Fake : Actions {
        val calls = ArrayList<String>()
        override fun start() { calls += "start" }
        override fun stop() { calls += "stop" }
        override fun pause() { calls += "pause" }
        override fun resume() { calls += "resume" }
        override fun setBall(on: Boolean) { calls += "ball $on" }
        override fun change(edit: (Settings) -> Settings) = store.update(edit)
        override fun play(r: Recording) { calls += "play" }
        override fun share(r: Recording) { calls += "share" }
        override fun delete(r: Recording) { calls += "delete" }
        override fun allowNotifications() {}
    }

    private val videos = listOf(
        Recording("content://v/1".toUri(), "OrbRec_2026-12-24_18-30-12.mp4", 754, 1_240_000_000, 1440, 3200, 0),
        Recording("content://v/2".toUri(), "OrbRec_2026-12-23_20-11-45.mp4", 61, 98_000_000, 2400, 1080, 0),
    )

    private fun screen(state: State = State.Idle, tab: Int = 0): Fake {
        val fake = Fake()
        compose.setContent {
            val s = store.state.collectAsStateNow()
            AppTheme(s) { MainScreen(s, state, videos, "1080 × 2400, 60 fps, H.264, about 17 Mbit/s", false, fake, tab) }
        }
        return fake
    }

    @androidx.compose.runtime.Composable
    private fun <T> kotlinx.coroutines.flow.StateFlow<T>.collectAsStateNow(): T {
        val v = androidx.compose.runtime.produceState(value) { collect { value = it } }
        return v.value
    }

    private fun shot(name: String) = compose.onNode(isRoot()).captureRoboImage("build/shots/$name.png")

    @Test fun recordScreen() {
        val fake = screen()
        shot("record-light")
        compose.onNodeWithText("2K").performClick()
        compose.onNodeWithText("120").performClick()
        assertEquals(1440, store.value.resolution)
        assertEquals(120, store.value.fps)
        shot("record-120")
        compose.onNodeWithText("Max for this phone").performClick()
        assertTrue(store.value.max)
        compose.onNodeWithText("Resolution").assertDoesNotExist()
        shot("record-max")
        compose.onNodeWithContentDescription("Start recording").performClick()
        assertEquals(listOf("start"), fake.calls)
    }

    @Test @Config(qualifiers = "+night") fun recordingScreen() {
        val fake = screen(State.Recording(83_000, 164_000_000, false, "1440 × 3200, 60 fps"))
        shot("recording-dark")
        compose.onNodeWithText("Pause").performClick()
        compose.onNodeWithContentDescription("Stop recording").performClick()
        assertEquals(listOf("pause", "stop"), fake.calls)
    }

    @Test @Config(qualifiers = "+night") fun videosScreen() {
        val fake = screen(tab = 1)
        shot("videos-dark")
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Delete"))[0].performClick()
        assertTrue(fake.calls.isEmpty())
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("delete"), fake.calls)
    }

    @Test @Config(qualifiers = "w411dp-h2900dp-night-xhdpi") fun settingsScreen() {
        screen(tab = 2)
        shot("settings-dark")
        compose.onNodeWithText("Shake to stop").performScrollTo().performClick()
        assertTrue(store.value.shakeToStop)
        compose.onNodeWithText("While recording").performScrollTo().performClick()
        compose.onNodeWithText("Faint").performClick()
        assertEquals(BallWhileRecording.FAINT, store.value.ballWhileRecording)
        compose.onNodeWithText("Reset all settings").performScrollTo().performClick()
        assertEquals(Settings(), store.value)
    }

    @Test fun settingsSurviveARestart() {
        val prefs = app.getSharedPreferences("other", Context.MODE_PRIVATE)
        val s = Settings(
            1440, 30, Codec.H265, Quality.MAX, 24, Direction.LANDSCAPE, false, false, 320, 150, true, BallWhileRecording.FAINT, 80, 40, 1, false,
            BallAction.OPEN, BallAction.NOTHING, true, 10, false, false, true, 3, false, 30, 500, "x", true, Look.DARK, true,
        )
        SettingsStore(prefs).update { s }
        assertEquals(s, SettingsStore(prefs).value)
    }

    @Test fun ballComesTapsAndGoes() {
        ShadowSettings.setCanDrawOverlays(true)
        store.update { it.copy(ball = true) }
        val service = Robolectric.buildService(RecorderService::class.java).create().startCommand(0, 1)
        val ball = overlays().single()
        val p = ball.layoutParams as WindowManager.LayoutParams
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, p.type)
        assertEquals("OrbRec is ready", shadowOf(service.get()).lastForegroundNotification.extras.getString("android.title"))

        ball.measure(0, 0); ball.layout(0, 0, p.width, p.height)
        val t = android.os.SystemClock.uptimeMillis()
        ball.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 20f, 20f, 0))
        ball.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, 20f, 20f, 0))
        assertEquals(StartActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)

        store.update { it.copy(ball = false) }
        service.get().onStartCommand(android.content.Intent(RecorderService.REFRESH), 0, 2)
        assertTrue(overlays().isEmpty())
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }

    private fun overlays(): List<View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        return (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).filter { it.contentDescription == "OrbRec" }
    }
}
