package app.truecut

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.truecut.edit.Clip
import app.truecut.edit.OVERLAYS
import app.truecut.edit.shownSize
import app.truecut.media.Probe
import app.truecut.ui.AppTheme
import app.truecut.ui.CropScreen
import app.truecut.ui.EditorActions
import app.truecut.ui.EditorScreen
import app.truecut.ui.ExportActions
import app.truecut.ui.ExportScreen
import app.truecut.ui.HomeScreen

class MainActivity : ComponentActivity(), EditorActions, ExportActions {
    private val model: EditorModel by viewModels()
    private var exporting by mutableStateOf(false)
    private var cropping by mutableStateOf(false)
    private var replacing: String? = null

    private val videos = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { model.add(it) }
    private val otherVideo = registerForActivityResult(PickVisualMedia()) { uri -> replacing?.let { old -> if (uri != null) model.replace(old, uri) } }
    private val otherSound = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> replacing?.let { old -> if (uri != null) model.replace(old, uri) } }
    private val overlay = registerForActivityResult(PickVisualMedia()) { if (it != null) model.addOverlay(it) }
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) model.startVoice() else model.note = Note("Without the microphone no voice can be recorded") }
    private val song = registerForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) model.addMusic(it) }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val both = PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        if (state == null) take(intent) else {
            replacing = state.getString("replacing")
            exporting = state.getBoolean("exporting")
        }
        setContent {
            val s by model.settings.state.collectAsStateWithLifecycle()
            val export by ExportService.state.collectAsStateWithLifecycle()
            AppTheme {
                val p = model.project
                if (p == null) { HomeScreen(model, s, ::pickVideos); return@AppTheme }
                BackHandler { if (exporting) back() else if (cropping) cropping = false else model.close() }
                val plan = model.plan(s)
                val clip = model.clip
                val overlay = model.overlay
                // The crop screen works with clips. For an overlay it gets one that looks the same.
                val shot = clip ?: overlay?.let { Clip(it.id, it.uri, it.from, it.from + it.end - it.start, turns = it.turns, mirror = it.mirror, crop = it.crop) }
                val video = shot?.let { Probe.facts(it.uri)?.video }
                if (exporting && plan != null) ExportScreen(p, plan, s, export, Probe::facts, this)
                else if (cropping && shot != null && video != null) {
                    val still by produceState<Bitmap?>(null, shot.id) {
                        val at = if (overlay != null) (overlay.from + model.time - overlay.start).coerceIn(shot.start, shot.end) else p.at(model.time)?.takeIf { p.clips[it.first].id == shot.id }?.second
                        value = Thumbs.still(this@MainActivity, shot.uri, at ?: shot.start)
                    }
                    CropScreen(shot, video, still, { cropping = false }) { new ->
                        model.change {
                            it.edit(shot.id) { c -> c.copy(crop = new.crop, turns = new.turns, mirror = new.mirror) }.editOverlay(shot.id) { o ->
                                // What is left keeps its size on the screen.
                                val before = shownSize(o, video).first
                                o.copy(crop = new.crop, turns = new.turns, mirror = new.mirror, size = (o.size * shownSize(new, video).first / before).coerceIn(OVERLAYS))
                            }
                        }
                        cropping = false
                    }
                } else {
                    // Only while the editor is seen, because phones have few decoders and the export needs them too.
                    val player = remember { ClipPlayer(applicationContext) }
                    DisposableEffect(player) { onDispose { player.release() } }
                    LifecycleStartEffect(player) { onStopOrDispose { model.stopVoice(); player.pause() } }
                    EditorScreen(model, s, player, this)
                }
            }
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("replacing", replacing)
        out.putBoolean("exporting", exporting)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** Videos that were shared or opened from the gallery start a new project. */
    private fun take(intent: Intent) {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            Intent.ACTION_EDIT -> listOfNotNull(intent.data)
            else -> return
        }.filter { it.scheme == "content" }
        if (uris.isEmpty()) return
        exporting = false; cropping = false
        model.close()
        model.add(uris)
    }

    override fun pickVideos() = videos.launch(both)
    override fun pickMusic() = song.launch(arrayOf("audio/*", "video/*"))
    override fun pickOverlay() = overlay.launch(both)
    override fun record() = microphone.launch(Manifest.permission.RECORD_AUDIO)
    override fun replace(uri: String) {
        replacing = uri
        // Sounds aren't in the gallery.
        if (Probe.facts(uri)?.video == null && model.project?.sounds?.any { it.uri == uri } == true) otherSound.launch(arrayOf("audio/*", "video/*")) else otherVideo.launch(both)
    }
    override fun crop() { model.note = null; cropping = true }

    override fun export() {
        if (ExportService.state.value !is ExportState.Running) ExportService.state.value = ExportState.Idle
        model.note = null
        exporting = true
    }

    override fun back() { exporting = false }
    override fun again() = back()
    override fun cancel() = ExportService.cancel(this)
    override fun change(edit: (Settings) -> Settings) = model.settings.update(edit)
    override fun snapAll() = model.snapAll()

    override fun start() {
        if (Build.VERSION.SDK_INT >= 33 && !asked) { asked = true; notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
        ExportService.start(this, model.project ?: return)
    }

    private fun result() = (ExportService.state.value as? ExportState.Done)?.result?.uri
    override fun play() { result()?.let { open(Library.playIntent(it)) } }
    override fun share() { result()?.let { open(Library.shareIntent(it)) } }

    private fun open(intent: Intent) = try { startActivity(intent) } catch (_: ActivityNotFoundException) { Toast.makeText(this, "No app on this phone can open this", Toast.LENGTH_LONG).show() }

    companion object { private var asked = false }
}
