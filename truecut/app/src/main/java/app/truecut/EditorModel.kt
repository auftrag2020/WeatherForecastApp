package app.truecut

import android.app.Application
import android.content.Intent
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.truecut.edit.Anim
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.ExportPlan
import app.truecut.edit.Music
import app.truecut.edit.Overlay
import app.truecut.edit.Project
import app.truecut.edit.SHORTEST
import app.truecut.edit.canvas
import app.truecut.edit.clampCaption
import app.truecut.edit.clampOverlay
import app.truecut.edit.nearestKeyframe
import app.truecut.edit.plan
import app.truecut.media.Pictures
import app.truecut.media.Probe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A short message, with something the person can do about it. */
class Note(val text: String, val action: String? = null, val run: () -> Unit = {})

enum class Edge { START, END }

/** Whether a cut may move to a place where the original data can be kept. NEAR only allows a distance that is hardly noticed. */
enum class Snap { NEAR, NEVER, ALWAYS }

/** Microseconds. */
private const val NEAR = 300_000L

class EditorModel(app: Application) : AndroidViewModel(app) {
    private val store = ProjectStore(File(app.filesDir, "projects"))
    val settings = SettingsStore.get(app)

    var projects by mutableStateOf<List<Project>>(emptyList())
        private set
    /** The open project, or null on the start screen. */
    var project by mutableStateOf<Project?>(null)
        private set
    var selected by mutableStateOf<Long?>(null)
    var time by mutableLongStateOf(0L)
    var note by mutableStateOf<Note?>(null)
    var loading by mutableStateOf(false)
        private set
    /** Videos of the open project that can't be opened any more. */
    var missing by mutableStateOf<Set<String>>(emptySet())
        private set
    private var loaded by mutableIntStateOf(0)

    private var past by mutableStateOf<List<Project>>(emptyList())
    private var future by mutableStateOf<List<Project>>(emptyList())
    private var lastKey: String? = null
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    val clip get() = project?.clips?.firstOrNull { it.id == selected }
    val caption get() = project?.captions?.firstOrNull { it.id == selected }
    val overlay get() = project?.overlays?.firstOrNull { it.id == selected }
    val sound get() = project?.sounds?.firstOrNull { it.id == selected }

    /** A voice is being recorded, from this time on. */
    var recording by mutableStateOf<Long?>(null)
        private set
    private var recorder: MediaRecorder? = null
    private var recorded: File? = null

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Probe.tidy(app, store.list().flatMap { it.files }) }
            refresh()
        }
    }

    fun refresh() { viewModelScope.launch { projects = withContext(Dispatchers.IO) { store.list() } } }

    fun delete(id: Long) { viewModelScope.launch { withContext(Dispatchers.IO) { store.delete(id) }; refresh() } }

    fun open(p: Project) {
        past = emptyList(); future = emptyList(); lastKey = null
        selected = null; time = 0; missing = emptySet(); project = p
        viewModelScope.launch { load(p.files) }
    }

    fun close() { stopVoice(); project = null; selected = null; refresh() }

    /** Reads the files' headers and returns the ones that worked. */
    private suspend fun load(uris: List<String>): List<String> {
        loading = true
        val problems = LinkedHashMap<String, String>()
        withContext(Dispatchers.IO) {
            uris.distinct().forEach { uri ->
                try {
                    if (Probe.read(getApplication(), uri).facts.video == null && project?.sounds?.any { it.uri == uri } != true) problems[uri] = "This file has no picture"
                } catch (e: Exception) { problems[uri] = ExportService.explain(e) }
            }
        }
        loading = false
        loaded++
        missing = problems.keys.filter { uri -> uri in project?.files.orEmpty() }.toSet()
        problems.values.firstOrNull()?.let { note = Note(it) }
        return uris.filter { it !in problems }
    }

    /** Pictures are copied into the app, videos stay where they are. */
    private suspend fun take(uris: List<Uri>): List<String> = withContext(Dispatchers.IO) {
        uris.mapNotNull { uri ->
            if (getApplication<Application>().contentResolver.getType(uri)?.startsWith("image/") != true) { keepAccess(uri); return@mapNotNull uri.toString() }
            try { Pictures.add(getApplication(), uri) } catch (e: Exception) { withContext(Dispatchers.Main) { note = Note(ExportService.explain(e)) }; null }
        }
    }

    /** Adds videos and pictures behind the clip at the playhead, or starts a new project with them. */
    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            loading = true
            put(load(take(uris))) { Probe.name(getApplication(), uris[0]).substringBeforeLast('.') }
        }
    }

    /** Adds a clip that is only black, for which no file is needed. */
    fun addBlack() {
        viewModelScope.launch {
            loading = true
            val made = try { withContext(Dispatchers.IO) { Pictures.black(getApplication()) } } catch (e: Exception) { loading = false; note = Note(ExportService.explain(e)); return@launch }
            put(load(listOf(made))) { "New video" }
        }
    }

    private suspend fun put(good: List<String>, name: () -> String) {
        if (good.isEmpty()) return
        val old = project
        val p = old ?: Project(System.currentTimeMillis(), withContext(Dispatchers.IO) { name() })
        var id = p.newId()
        val new = good.map { Clip(id++, it, 0, if (still(it)) STILL else Probe.facts(it)!!.length) }
        val at = if (p.clips.isEmpty()) 0 else p.at(time)!!.first + 1
        val result = p.copy(clips = p.clips.take(at) + new + p.clips.drop(at))
        if (old == null) result.copy(changed = System.currentTimeMillis()).let { open(it); save(it) } else { change { result }; time = result.startOf(at); selected = new[0].id }
    }

    private fun still(uri: String) = Probe.facts(uri)?.video?.still == true

    /** Shows the picture at the playhead for a while. It is cut into the clip there. */
    fun freeze() {
        val p = project ?: return
        val (i, at) = p.at(time) ?: return
        val c = p.clips[i]
        if (still(c.uri)) { note = Note("This is already a still picture. Drag its edges to show it longer."); return }
        viewModelScope.launch {
            loading = true
            val picture = try {
                withContext(Dispatchers.IO) { Pictures.frame(getApplication(), c.uri, at)?.let { Pictures.save(getApplication(), it, true) }?.also { Probe.read(getApplication(), it) } }
            } catch (_: Exception) { null }
            loading = false
            val now = project
            if (picture == null || now == null) { note = Note("This picture can't be frozen"); return@launch }
            val (new, id) = now.freeze(c.id, at, picture, STILL) ?: return@launch
            change { new }
            selected = id
            time = new.startOf(new.clips.indexOfFirst { it.id == id })
        }
    }

    /** Sets how long a picture is shown. */
    fun show(id: Long, length: Long) = change("length$id") { it.edit(id) { c -> c.copy(start = 0, end = length.coerceIn(SHORTEST, Pictures.ENDLESS)) } }

    /** Puts a picture or video on top, starting at the playhead. */
    fun addOverlay(uri: Uri) {
        viewModelScope.launch {
            loading = true
            val good = load(take(listOf(uri))).firstOrNull() ?: return@launch
            val facts = Probe.facts(good)!!
            change { p ->
                val from = time.coerceIn(0, max(0, p.length - 500_000))
                val length = if (facts.video!!.still) STILL else facts.length
                val (w, h) = canvas(p, Probe::facts)
                val shape = facts.video.let { it.shownWidth / it.shownHeight.toFloat() }
                // Half as wide as the picture, but tall ones not more than half as high.
                val size = min(.5f, .5f * h * shape / w)
                p.copy(overlays = p.overlays + clampOverlay(Overlay(p.newId(), good, from, from + length, size = size), p.length))
            }
            project!!.overlays.lastOrNull()?.let { selected = it.id; time = it.start }
        }
    }

    /** A new start or end. For a video a new start also cuts off its beginning, like for a clip. */
    fun overlayTimes(id: Long, start: Long, end: Long, moved: Boolean) = change { p ->
        p.editOverlay(id) { o ->
            if (moved) { val length = o.end - o.start; val at = start.coerceIn(0, max(0, p.length - SHORTEST)); return@editOverlay clampOverlay(o.copy(start = at, end = at + length), p.length) }
            val file = if (still(o.uri)) null else Probe.facts(o.uri)?.length
            // There is no video before its first picture.
            val from = if (file == null) start else max(start, o.start - o.from)
            val at = clampOverlay(o.copy(start = from, end = end), p.length)
            val skipped = if (file == null) 0 else (o.from + at.start - o.start).coerceAtLeast(0)
            at.copy(from = skipped, end = if (file == null) at.end else min(at.end, at.start + file - skipped))
        }
    }

    fun soundTimes(id: Long, start: Long, end: Long, moved: Boolean) = change { p ->
        p.editSound(id) { m ->
            val stops = m.stops(p.length)
            if (moved) { val at = start.coerceIn(0, max(0, p.length - SHORTEST)); return@editSound m.copy(start = at, end = if (m.end == Long.MAX_VALUE) m.end else at + stops - m.start) }
            val first = max(0, if (m.loop) 0 else m.start - m.from)
            val at = start.coerceIn(first, max(first, stops - SHORTEST))
            m.copy(start = at, from = if (m.loop) m.from else m.from + at - m.start, end = if (end == stops) m.end else end.coerceAtLeast(at + SHORTEST).let { if (it >= p.length) Long.MAX_VALUE else it })
        }
    }

    fun duplicate(id: Long) {
        val new = project?.newId() ?: return
        change { it.duplicate(id) }
        if (project!!.has(new)) selected = new
    }

    /** The microphone must be allowed already. */
    fun startVoice() {
        val app = getApplication<Application>()
        val file = Pictures.file(app, "m4a")
        try {
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else MediaRecorder()
            recorder = r
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(48_000)
            r.setAudioEncodingBitRate(192_000)
            r.setOutputFile(file.path)
            r.prepare()
            r.start()
            recorded = file
            recording = time
        } catch (_: Exception) {
            recorder?.release()
            recorder = null
            file.delete()
            note = Note("The microphone can't be used right now")
        }
    }

    fun stopVoice() {
        val at = recording ?: return
        val file = recorded!!
        recording = null
        // It fails when there was no time to record anything.
        val ok = try { recorder?.stop(); true } catch (_: RuntimeException) { false }
        recorder?.release()
        recorder = null
        if (!ok) { file.delete(); return }
        val uri = Uri.fromFile(file).toString()
        val open = project?.id
        viewModelScope.launch {
            try {
                val media = withContext(Dispatchers.IO) { Probe.read(getApplication(), uri) }
                if (project?.id != open) return@launch
                change { p -> p.copy(sounds = p.sounds + Music(uri, "Voice", media.facts.length, 1f, loop = false, id = p.newId(), start = at)) }
                selected = project!!.sounds.last().id
            } catch (e: Exception) { note = Note(ExportService.explain(e)) }
        }
    }

    override fun onCleared() { recorder?.release() }

    /** Uses another file in place of one that is gone. */
    fun replace(old: String, uri: Uri) {
        viewModelScope.launch {
            loading = true
            val new = load(take(listOf(uri))).firstOrNull() ?: return@launch
            val length = Probe.facts(new)!!.length
            change { p ->
                p.copy(clips = p.clips.map { c ->
                    if (c.uri != old) c else {
                        val end = min(c.end, length)
                        c.copy(uri = new, start = if (c.start <= end - SHORTEST) c.start else 0, end = end)
                    }
                }, overlays = p.overlays.map { o ->
                    if (o.uri != old) o else {
                        val from = if (o.from <= length - SHORTEST) o.from else 0
                        o.copy(uri = new, from = from, end = min(o.end, o.start + length - from))
                    }
                }, sounds = p.sounds.map { m -> if (m.uri == old) m.copy(uri = new, length = length, from = 0) else m })
            }
            load(project!!.files)
        }
    }

    /** Without this the project could not open its videos after a restart. Videos shared from other apps don't offer it. */
    private fun keepAccess(uri: Uri) {
        try { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) {}
    }

    /** Changes the project. Changes in a row with the same [key], like the steps of a slider, are undone together. */
    fun change(key: String? = null, edit: (Project) -> Project) {
        val old = project ?: return
        val new = edit(old).let { it.copy(changed = System.currentTimeMillis()) }
        if (new.copy(changed = 0) == old.copy(changed = 0)) return
        if (key == null || key != lastKey) past = (past + old).takeLast(100)
        lastKey = key
        future = emptyList()
        set(new)
    }

    /** The next change starts a new step for undo. */
    fun settle() { lastKey = null }

    fun undo() { val p = past.lastOrNull() ?: return; future = future + project!!; past = past.dropLast(1); lastKey = null; set(p) }
    fun redo() { val p = future.lastOrNull() ?: return; past = past + project!!; future = future.dropLast(1); lastKey = null; set(p) }

    private fun set(p: Project) {
        project = p
        time = time.coerceIn(0, max(0, p.length))
        if (selected?.let(p::has) == false) selected = null
        save(p)
    }

    private val saver = Dispatchers.IO.limitedParallelism(1)
    private fun save(p: Project) { viewModelScope.launch(saver) { store.save(p) } }

    /** How the project would be exported now. Null while videos are loading or missing. */
    fun plan(s: Settings): ExportPlan? {
        loaded // Read, so that screens notice when a file has been loaded.
        val p = project ?: return null
        if (p.clips.isEmpty() || p.files.any { Probe.facts(it) == null } || p.clips.any { Probe.facts(it.uri)?.video == null }) return null
        return plan(p, s.codec, s.fidelity, Probe::facts)
    }

    /** Cuts only move to copy points while everything else in the project still allows the picture to be copied. */
    private fun snapping() = settings.value.snap && plan(settings.value)?.exact == true

    fun split(to: Snap = Snap.NEAR) {
        val p = project ?: return
        val (i, at) = p.at(time) ?: return
        val c = p.clips[i]
        val keyframes = Probe.facts(c.uri)?.video?.keyframes
        val free = if (keyframes == null || !snapping()) null else nearestKeyframe(keyframes, at, c.start + SHORTEST, c.end - SHORTEST)
        val wanted = if (free != null && (to == Snap.ALWAYS || to == Snap.NEAR && abs(free - at) <= NEAR * c.speed)) free else at
        val new = p.split(c.id, wanted)
        if (new == null) { note = Note("Move the playhead further into the clip to split it"); return }
        val before = time
        change { new }
        time = new.startOf(i + 1)
        selected = new.clips[i + 1].id
        tell("Cut", free, at, wanted, c.speed, to) { undo(); time = before; split(it) }
    }

    fun trim(id: Long, edge: Edge, to: Long, snap: Snap = Snap.NEAR) {
        val p = project ?: return
        val i = p.clips.indexOfFirst { it.id == id }
        val c = p.clips.getOrNull(i) ?: return
        val facts = Probe.facts(c.uri) ?: return
        val limits = if (edge == Edge.START) 0L..max(0, c.end - SHORTEST) else min(c.start + SHORTEST, facts.length)..facts.length
        val wanted = to.coerceIn(limits)
        // Only starts need a copy point. An end can be anywhere.
        val free = if (edge == Edge.START && snapping()) nearestKeyframe(facts.video!!.keyframes, wanted, limits.first, limits.last) else null
        val at = if (free != null && (snap == Snap.ALWAYS || snap == Snap.NEAR && abs(free - wanted) <= NEAR * c.speed)) free else wanted
        change { it.edit(id) { c -> if (edge == Edge.START) c.copy(start = at) else c.copy(end = at) } }
        val now = project!!
        time = if (edge == Edge.START) now.startOf(i) else max(now.startOf(i), now.startOf(i) + now.clips[i].length - 40_000)
        tell("Start", free, wanted, at, c.speed, snap) { undo(); trim(id, edge, to, it) }
    }

    /** Offers the other choice, when there is one: exactly where the person cut, or the closest place that keeps the original data. */
    private fun tell(what: String, free: Long?, wanted: Long, got: Long, speed: Float, snap: Snap, again: (Snap) -> Unit) {
        if (free == null || snap != Snap.NEAR) return
        val apart = (abs(free - wanted) / speed).toLong()
        if (got != wanted) { if (apart > 50_000) note = Note("$what moved by ${seconds(apart)} so nothing is re-encoded", "Cut exactly") { again(Snap.NEVER) } }
        else if (apart > 0) note = Note("Cut exactly here, so the video will be re-encoded", "Move by ${seconds(apart)} to avoid that") { again(Snap.ALWAYS) }
    }

    /** Moves every start to the closest copy point, so that the picture can be copied. */
    fun snapAll() = change { p ->
        val clips = p.clips.toMutableList()
        for (i in clips.indices) {
            val c = clips[i]
            val v = Probe.facts(c.uri)?.video ?: continue
            val at = nearestKeyframe(v.keyframes, c.start, 0, c.end - SHORTEST) ?: continue
            // Where a video was only split, the piece before it has to end where this one now starts.
            val before = clips.getOrNull(i - 1)
            if (before != null && before.uri == c.uri && before.end == c.start && at - before.start >= SHORTEST) clips[i - 1] = before.copy(end = at)
            clips[i] = c.copy(start = at)
        }
        p.copy(clips = clips)
    }

    /** A text, or with an emoji a sticker. */
    fun addCaption(sticker: String? = null) {
        val p = project ?: return
        val id = p.newId()
        val from = time.coerceAtMost(max(0, p.length - 1_000_000))
        val new = clampCaption(Caption(id, "Text", from, from + 3_000_000), p.length)
        // Not on top of a text that is seen at the same time.
        val taken = p.captions.filter { it.start < new.end && it.end > new.start }.map { it.y }
        val y = listOf(.8f, .65f, .5f, .35f, .2f).firstOrNull { y -> taken.none { abs(it - y) < .1f } } ?: new.y
        change { it.copy(captions = it.captions + if (sticker == null) new.copy(y = y) else new.copy(text = sticker, y = .5f, size = .25f, box = false, enter = Anim.POP)) }
        selected = id
        time = project!!.captions.last().start
    }

    fun addMusic(uri: Uri) {
        keepAccess(uri)
        viewModelScope.launch {
            try {
                val (media, name) = withContext(Dispatchers.IO) { Probe.read(getApplication(), uri.toString()) to Probe.name(getApplication(), uri) }
                if (media.sound == null) { note = Note("This file has no sound"); return@launch }
                val first = project?.sounds.isNullOrEmpty()
                change { p ->
                    // The first one usually is the background music of the whole video.
                    p.copy(sounds = p.sounds + Music(uri.toString(), name.substringBeforeLast('.'), media.facts.length, loop = first, id = p.newId(), start = if (first) 0 else time.coerceAtMost(max(0, p.length - SHORTEST))))
                }
                selected = project!!.sounds.last().id
            } catch (e: Exception) { note = Note(ExportService.explain(e)) }
        }
    }

    companion object {
        /** How long a picture is shown at first. */
        private const val STILL = 3_000_000L
    }
}

fun seconds(us: Long) = String.format(java.util.Locale.ROOT, "%.1f s", us / 1e6)
fun clock(us: Long): String {
    val t = max(0, us) / 100_000
    return if (t >= 36000) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", t / 36000, t / 600 % 60, t / 10 % 60)
    else String.format(java.util.Locale.ROOT, "%d:%02d.%d", t / 600, t / 10 % 60, t % 10)
}
