package app.orbrec

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.orbrec.rec.Encoders
import app.orbrec.rec.VideoSpec
import app.orbrec.rec.videoSpecs
import app.orbrec.rec.resolved
import app.orbrec.ui.Actions
import app.orbrec.ui.AppTheme
import app.orbrec.ui.MainScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

class MainActivity : ComponentActivity(), Actions {
    private val store by lazy { SettingsStore.get(this) }
    private var visits by mutableIntStateOf(0)
    private var notificationsOff by mutableStateOf(false)
    private var ballWanted = false
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) openNotificationSettings()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ballWanted = state?.getBoolean("ballWanted") ?: false
        enableEdgeToEdge()
        setContent {
            val s by store.state.collectAsStateWithLifecycle()
            val recorder by Status.state.collectAsStateWithLifecycle()
            val saved by Status.saved.collectAsStateWithLifecycle()
            val recordings by produceState(emptyList<Recording>(), saved, visits) { value = withContext(Dispatchers.IO) { Library.list(this@MainActivity) } }
            val effective by produceState("", s.resolution, s.fps, s.codec, s.quality, s.bitrate, s.direction, s.max, visits) { value = withContext(Dispatchers.Default) { describe(s) } }
            LaunchedEffect(s.ballColor, s.ballSize, s.ballOpacity) { if (s.ball) RecorderService.send(this@MainActivity, RecorderService.REFRESH) }
            AppTheme(s) { MainScreen(s, recorder, recordings, effective, notificationsOff, this) }
        }
    }

    override fun onResume() {
        super.onResume()
        visits++
        notificationsOff = !NotificationManagerCompat.from(this).areNotificationsEnabled()
        val allowed = android.provider.Settings.canDrawOverlays(this)
        if (ballWanted && allowed) store.update { it.copy(ball = true) }
        if (!allowed && store.value.ball) store.update { it.copy(ball = false) }
        ballWanted = false
        if (store.value.ball) RecorderService.send(this, RecorderService.REFRESH)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("ballWanted", ballWanted)
    }

    /** Says what the phone will really record, which can be less than what was picked. */
    private fun describe(picked: Settings): String {
        val screen = screenSize()
        val rate = screenRate()
        val s = picked.resolved(rate)
        val spec = Encoders.best(s, screen.x, screen.y)
            ?: return "Your phone does not promise to manage this. Try a lower resolution."
        return describe(s, spec, videoSpecs(s, screen.x, screen.y).first(), min(screen.x, screen.y), rate)
    }

    override fun start() = startActivity(StartActivity.intent(this))
    override fun stop() = RecorderService.send(this, RecorderService.STOP)
    override fun pause() = RecorderService.send(this, RecorderService.PAUSE)
    override fun resume() = RecorderService.send(this, RecorderService.RESUME)
    override fun change(edit: (Settings) -> Settings) = store.update(edit)

    override fun setBall(on: Boolean) {
        if (on && !android.provider.Settings.canDrawOverlays(this)) {
            ballWanted = true
            Toast.makeText(this, "Allow OrbRec to appear on top, then come back", Toast.LENGTH_LONG).show()
            open(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri()))
            return
        }
        store.update { it.copy(ball = on) }
        RecorderService.send(this, RecorderService.REFRESH)
    }

    override fun play(r: Recording) = open(Library.playIntent(r.uri))
    override fun share(r: Recording) = startActivity(Library.shareIntent(r.uri))

    override fun delete(r: Recording) {
        if (!Library.delete(this, r.uri)) Toast.makeText(this, "This video can only be deleted in your gallery", Toast.LENGTH_LONG).show()
        Status.saved.value++
    }

    override fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings()
    }

    private fun openNotificationSettings() =
        open(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))

    private fun open(intent: Intent) = try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this phone can open this", Toast.LENGTH_LONG).show()
    }
}

fun describe(s: Settings, spec: VideoSpec, wanted: VideoSpec, screenShortSide: Int, screenRate: Int): String {
    val lower = spec.shortSide < wanted.shortSide || spec.fps < s.fps
    return buildString {
        append("${spec.width} × ${spec.height}, ${if (spec.everyFrame) "up to " else ""}${spec.fps} fps, ${spec.codec.label}, about ${(spec.bitrate + 500_000) / 1_000_000} Mbit/s")
        if (lower) append(". Your phone doesn't promise to manage the resolution and frame rate you picked, so it uses this.")
        else if (s.resolution > screenShortSide) append(". Your screen only shows ${screenShortSide}p, so this gives a larger file but no extra detail.")
        else if (spec.fps > screenRate) append(". Your screen only shows $screenRate fps, so the video can't get smoother than that.")
    }
}
