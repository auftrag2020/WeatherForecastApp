package de.stundenblick.app

import android.app.NotificationManager
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import de.stundenblick.app.FakeUntis.Companion.entry
import de.stundenblick.app.data.ReminderMode
import de.stundenblick.app.data.Repository
import de.stundenblick.app.data.SecretStore
import de.stundenblick.app.data.SubjectPrefs
import de.stundenblick.app.data.ThemeMode
import de.stundenblick.app.model.Kind
import de.stundenblick.app.net.Credentials
import de.stundenblick.app.net.LoginException
import de.stundenblick.app.net.UntisClient
import de.stundenblick.app.notify.Notifier
import de.stundenblick.app.ui.AppTheme
import de.stundenblick.app.ui.LoginScreen
import de.stundenblick.app.ui.MainScreen
import de.stundenblick.app.widget.DayWidget
import de.stundenblick.app.widget.NowWidget
import de.stundenblick.app.widget.WidgetConfig
import de.stundenblick.app.widget.WidgetPrefs
import de.stundenblick.app.widget.WidgetTheme
import de.stundenblick.app.widget.Widgets
import de.stundenblick.app.work.Due
import de.stundenblick.app.work.Scheduler
import de.stundenblick.app.work.Sync
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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
import java.time.LocalDateTime

class MemorySecrets : SecretStore {
    val map = mutableMapOf<String, String>()
    override fun get(name: String) = map[name]
    override fun put(name: String, value: String?) { if (value == null) map.remove(name) else map[name] = value }
}

/** The real app with an in-memory secret store, because Robolectric has no Android Keystore. */
class TestApp : App() {
    var server: FakeUntis? = null
    var now: LocalDateTime = LocalDateTime.of(2027, 1, 11, 9, 58)
    override val repository by lazy { Repository(this, settings, MemorySecrets(), { c, s -> UntisClient(c, s, server!!.url) }, { now }) }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as TestApp
    private val monday = java.time.LocalDate.of(2027, 1, 11)
    private val posted get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        .filter { it.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0 }.map { it.extras.getString("android.title") + " | " + it.extras.getCharSequence("android.bigText") }

    @Before fun setUp() {
        org.robolectric.shadows.ShadowLog.stream = System.out
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        de.stundenblick.app.ui.clock = { app.now }
    }

    @After fun tearDown() { app.server?.close() }

    // ---- From WebUntis to the notification ----

    @Test fun `a change in WebUntis becomes a notification exactly once`() = runBlocking {
        val f = FakeUntis().also { app.server = it }
        fun plan(changed: Boolean) {
            f.days[monday] = listOf(
                entry(1, monday, "10:40", "11:25", "M", "BER", "R1", status = if (changed) "CANCELLED" else "REGULAR"),
                entry(2, monday, "11:30", "12:15", "M", "BER", "R1", status = if (changed) "CANCELLED" else "REGULAR"),
                if (changed) entry(3, monday, "12:30", "13:15", "D", "VOG", "R1", "CHANGED", oldTeacher = "KLE", text = "Lesen S. 12") else entry(3, monday, "12:30", "13:15", "D", "KLE", "R1"),
                if (changed) entry(4, monday, "14:00", "14:45", "E", "WAL", "R7", "CHANGED", oldRoom = "R1") else entry(4, monday, "14:00", "14:45", "E", "WAL", "R1"),
            )
        }
        val repo = app.repository
        plan(false)
        repo.login(Credentials("x", "schule", "max", "geheim"))
        assertTrue(repo.sync())
        Sync.report(app, repo, app.now)
        assertEquals(emptyList<String>(), posted)

        plan(true)
        assertTrue(repo.sync())
        Sync.report(app, repo, app.now)
        posted.forEach(::println)
        assertEquals(3, posted.size)
        assertTrue(posted.any { it.startsWith("M lang entfällt | Heute, 10:40–12:15") })
        assertTrue(posted.any { it.startsWith("D lang: Vertretung") && "Karin Vogel statt Klein" in it && "Lesen S. 12" in it })
        assertTrue(posted.any { it.startsWith("E lang jetzt in R7") && "R7 statt R1" in it })

        app.getSystemService(NotificationManager::class.java).cancelAll()
        repo.sync()
        Sync.report(app, repo, app.now)
        assertEquals(emptyList<String>(), posted)
    }

    @Test fun `muted subjects and switched off kinds stay silent`() = runBlocking {
        val f = FakeUntis().also { app.server = it }
        val repo = app.repository
        f.days[monday] = listOf(entry(1, monday, "10:40", "11:25", "M", "BER", "R1"), entry(2, monday, "11:30", "12:15", "D", "KLE", "R1"), entry(3, monday, "12:30", "13:15", "E", "WAL", "R1"))
        repo.login(Credentials("x", "schule", "max", "geheim"))
        repo.sync(); Sync.report(app, repo, app.now)
        app.settings.setSubject("M", SubjectPrefs(muted = true))
        app.settings.setNotifies(Kind.ROOM, false)
        f.days[monday] = listOf(entry(1, monday, "10:40", "11:25", "M", "BER", "R1", "CANCELLED"), entry(2, monday, "11:30", "12:15", "D", "KLE", "R2", "CHANGED", oldRoom = "R1"), entry(3, monday, "12:30", "13:15", "E", "WAL", "R1", "CANCELLED"))
        repo.sync(); Sync.report(app, repo, app.now)
        assertEquals(1, posted.size)
        assertTrue(posted.single().startsWith("E lang entfällt"))
    }

    @Test fun `a wrong password is never retried and offline keeps the plan`() = runBlocking {
        val f = FakeUntis().also { app.server = it }
        val repo = app.repository
        f.days[monday] = listOf(entry(1, monday, "10:40", "11:25", "M", "BER", "R1"))
        assertThrows(LoginException::class.java) { runBlocking { repo.login(Credentials("x", "schule", "max", "falsch")) } }
        assertFalse(repo.loggedIn.value)
        repo.login(Credentials("x", "schule", "max", "geheim"))
        repo.sync()
        f.serverError = true
        assertFalse(repo.sync())
        assertEquals(1, repo.visible().size)
        assertFalse(repo.sync.value.loginNeeded)
        f.serverError = false
        assertTrue(repo.sync())
    }

    @Test fun `teachers get their full names and the session survives`() = runBlocking {
        val f = FakeUntis().also { app.server = it }
        f.days[monday] = listOf(entry(1, monday, "10:40", "11:25", "M", "BER", "R1"), entry(2, monday, "11:30", "12:15", "D", "WAL", "R1"))
        val repo = app.repository
        repo.login(Credentials("x", "schule", "max", "geheim"))
        assertTrue(repo.sync()); assertTrue(repo.sync())
        // Two active teachers share WAL, so the app must not guess.
        assertEquals(listOf("Anna Berger", "WAL lang"), repo.visible().map { it.teacherText(true) })
        assertEquals(1, f.requests.count { "getAppSharedSecret" in it })
        assertEquals(1, f.requests.count { "\"authenticate\"" in it })
    }

    @Test fun `a school that keeps first names private still shows its plan`() = runBlocking {
        val f = FakeUntis().also { app.server = it }
        f.shareNames = false
        f.days[monday] = listOf(entry(1, monday, "10:40", "11:25", "M", "BER", "R1"))
        val repo = app.repository
        repo.login(Credentials("x", "schule", "max", "geheim"))
        assertTrue(repo.sync())
        assertEquals("BER lang", repo.visible().single().teacherText(true))
        assertFalse(repo.sync.value.loginNeeded)
    }

    @Test fun `reminders and the overview are planned`() = runBlocking {
        app.repository.startDemo(); app.repository.sync()
        app.settings.reminder = ReminderMode.FIRST
        app.settings.summary = true
        val due = Scheduler.upcoming(app.repository, monday.atTime(7, 0))
        assertTrue(due.any { it is Due.Reminder && it.at == monday.atTime(7, 50) })
        assertEquals(1, due.count { it is Due.Reminder && it.at.toLocalDate() == monday })
        assertTrue(due.any { it is Due.Summary && it.at == monday.atTime(19, 0) && it.date == monday.plusDays(1) })
        Notifier.showSummary(app, app.repository, monday.plusDays(1), monday)
        assertTrue(posted.single().startsWith("Morgen in der Schule"))
    }

    // ---- Pictures to look at ----

    private fun demo() = runBlocking { app.repository.startDemo(); app.repository.sync() }
    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.setContent { AppTheme(app.settings, content) }
        save(name)
    }
    private fun save(name: String) {
        rule.mainClock.advanceTimeBy(1500)
        rule.onAllNodes(isRoot()).onLast().captureRoboImage(File("build/shots/$name.png"), RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = .5)))
    }

    @Test fun day() { demo(); shot("day") { MainScreen(app, 0, null) {} } }
    @Test fun parallel() {
        val f = FakeUntis().also { app.server = it }
        f.days[monday] = listOf(
            entry(1, monday, "07:40", "08:25", "Religion", "BER", "R101"), entry(2, monday, "07:40", "08:25", "Ethik", "KLE", "R204", "CHANGED", oldRoom = "R1"),
            entry(3, monday, "08:30", "09:15", "Mathe", "WAL", "R1"),
            entry(4, monday, "09:35", "11:05", "Chemie", "VOG", "CH1"), entry(5, monday, "09:35", "10:20", "Physik", "SOM", "PH2", "CANCELLED"), entry(6, monday, "10:25", "11:05", "Musik", "HAR", "MU"),
            entry(7, monday, "11:25", "12:10", "Franz", "A", "R1"), entry(8, monday, "11:25", "12:10", "Latein", "B", "R2"), entry(9, monday, "11:25", "12:10", "Spanisch", "C", "R3"),
            entry(10, monday, "12:15", "13:00", "K1", "A", "R1"), entry(11, monday, "12:15", "13:00", "K2", "B", "R2"), entry(12, monday, "12:15", "13:00", "K3", "C", "R3"), entry(13, monday, "12:15", "13:00", "K4", "D", "R4"),
        )
        runBlocking { app.repository.login(Credentials("x", "schule", "max", "geheim")); app.repository.sync() }
        widget("widget_parallel", DayWidget::class.java, 340, 400) { Widgets.day(app, app.repository, it, WidgetPrefs(), app.now) }
        shot("parallel") { MainScreen(app, 0, null) {} }
        val tops = listOf("Religion lang", "Ethik lang").map { rule.onAllNodesWithText(it).onFirst().fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops[0], tops[1])
    }
    @Test fun week() {
        demo()
        app.settings.startView = de.stundenblick.app.data.StartView.WEEK
        shot("week") { MainScreen(app, 0, null) {} }
    }
    @Test fun dark() { demo(); app.settings.theme = ThemeMode.DARK; app.settings.accent = 0xff00897b.toInt(); shot("day_dark") { MainScreen(app, 0, null) {} } }
    @Test fun changes() { demo(); shot("changes") { MainScreen(app, 0, null, startTab = 1) {} } }
    @Test fun settings() { demo(); shot("settings") { MainScreen(app, 0, null, startTab = 2) {} } }
    @Test @Config(qualifiers = "w411dp-h4600dp-mdpi") fun settingsLong() { demo(); shot("settings_long") { MainScreen(app, 0, null, startTab = 2) {} } }
    @Test fun login() = shot("login") { LoginScreen(app, null, false) {} }
    @Test @Config(qualifiers = "w411dp-h1100dp-xhdpi") fun widgetConfig() = shot("widget_config") { WidgetConfig(WidgetPrefs(), true, {}, {}) }
    @Test fun sheet() {
        demo()
        shot("day") { MainScreen(app, 0, null) {} }
        rule.onAllNodesWithText("Physik").onFirst().let { runCatching { it.performClick() } }
        rule.onAllNodesWithText("Deutsch").onFirst().performClick()
        save("sheet")
    }

    private fun widget(name: String, type: Class<*>, w: Int, h: Int, build: (Int) -> RemoteViews) {
        val d = app.resources.displayMetrics.density
        val host = AppWidgetHostView(app)
        host.setAppWidget(1, AppWidgetProviderInfo().apply { provider = ComponentName(app, type) })
        val parent = FrameLayout(app).apply { setBackgroundColor(0xff6f8fae.toInt()); setPadding(24, 24, 24, 24); addView(host) }
        // Applied by hand: Robolectric's updateAppWidget does not pass on the host view, which lists need.
        host.addView(build(1).apply(app, host))
        repeat(3) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            parent.measure(View.MeasureSpec.makeMeasureSpec((w * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((h * d).toInt(), View.MeasureSpec.EXACTLY))
            parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
        }
        host.findViewById<android.widget.ListView>(R.id.list)?.let { println("$name rows=${it.childCount} adapter=${it.adapter} count=${it.adapter?.count}") }
        val b = Bitmap.createBitmap(parent.width, parent.height, Bitmap.Config.ARGB_8888)
        parent.draw(Canvas(b))
        File("build/shots").mkdirs()
        File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test @Config(sdk = [31, 34]) fun widgetList() {
        demo()
        widget("widget_day_${android.os.Build.VERSION.SDK_INT}", DayWidget::class.java, 340, 330) { Widgets.day(app, app.repository, it, WidgetPrefs(), app.now) }
    }

    @Test fun widgets() {
        demo()
        val r = app.repository
        widget("widget_day", DayWidget::class.java, 340, 330) { Widgets.day(app, r, it, WidgetPrefs(), app.now) }
        widget("widget_day_dark", DayWidget::class.java, 340, 330) { Widgets.day(app, r, it, WidgetPrefs(theme = WidgetTheme.DARK, opacity = 75, textPercent = 110), app.now) }
        widget("widget_now", NowWidget::class.java, 340, 140) { Widgets.now(app, r, WidgetPrefs(), app.now) }
        widget("widget_now_dark", NowWidget::class.java, 340, 140) { Widgets.now(app, r, WidgetPrefs(theme = WidgetTheme.DARK, tint = true), monday.atTime(20, 0)) }
        assertEquals(0, AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, DayWidget::class.java)).size)
    }
}
