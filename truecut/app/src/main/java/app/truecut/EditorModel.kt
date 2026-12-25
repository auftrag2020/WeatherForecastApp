package app.truecut

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.truecut.edit.Caption
import app.truecut.edit.Clip
import app.truecut.edit.ExportPlan
import app.truecut.edit.Music
import app.truecut.edit.Project
import app.truecut.edit.SHORTEST
import app.truecut.edit.clampCaption
import app.truecut.edit.nearestKeyframe
import app.truecut.edit.plan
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

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Probe.tidy(app, store.list().flatMap { p -> p.clips.map { it.uri } + listOfNotNull(p.music?.uri) }) }
            refresh()
        }
    }

    fun refresh() { viewModelScope.launch { projects = withContext(Dispatchers.IO) { store.list() } } }

    fun delete(id: Long) { viewModelScope.launch { withContext(Dispatchers.IO) { store.delete(id) }; refresh() } }

    fun open(p: Project) {
        past = emptyList(); future = emptyList(); lastKey = null
        selected = null; time = 0; missing = emptySet(); project = p
        viewModelScope.launch { load(p.clips.map { it.uri }) }
    }

    fun close() { project = null; selected = null; refresh() }

    /** Reads the files' headers and returns the ones that worked. */
    private suspend fun load(uris: List<String>): List<String> {
        loading = true
        val problems = LinkedHashMap<String, String>()
        withContext(Dispatchers.IO) {
            uris.distinct().forEach { uri ->
                try {
                    if (Probe.read(getApplication(), uri).video == null) problems[uri] = "This file has no picture"
                } catch (e: Exception) { problems[uri] = ExportService.explain(e) }
            }
        }
        loading = false
        loaded++
        missing = problems.keys.filter { uri -> project?.clips?.any { it.uri == uri } == true }.toSet()
        problems.values.firstOrNull()?.let { note = Note(it) }
        return uris.filter { it !in problems }
    }

    /** Adds videos behind the clip at the playhead, or starts a new project with them. */
    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        uris.forEach(::keepAccess)
        viewModelScope.launch {
            val good = load(uris.map { it.toString() })
            if (good.isEmpty()) return@launch
            val old = project
            val p = old ?: Project(System.currentTimeMillis(), withContext(Dispatchers.IO) { Probe.name(getApplication(), Uri.parse(good[0])).substringBeforeLast('.') })
            var id = p.newId()
            val new = good.map { Clip(id++, it, 0, Probe.facts(it)!!.length) }
            val at = if (p.clips.isEmpty()) 0 else p.at(time)!!.first + 1
            val result = p.copy(clips = p.clips.take(at) + new + p.clips.drop(at))
            if (old == null) result.copy(changed = System.currentTimeMillis()).let { open(it); save(it) } else { change { result }; time = result.startOf(at); selected = new[0].id }
        }
    }

    /** Uses another file in place of one that is gone. */
    fun replace(old: String, uri: Uri) {
        keepAccess(uri)
        viewModelScope.launch {
            val new = load(listOf(uri.toString())).firstOrNull() ?: return@launch
            val length = Probe.facts(new)!!.length
            change { p ->
                p.copy(clips = p.clips.map { c ->
                    if (c.uri != old) c else {
                        val end = min(c.end, length)
                        c.copy(uri = new, start = if (c.start <= end - SHORTEST) c.start else 0, end = end)
                    }
                })
            }
            load(project!!.clips.map { it.uri })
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
        if (selected != MUSIC && p.clips.none { it.id == selected } && p.captions.none { it.id == selected }) selected = null
        if (selected == MUSIC && p.music == null) selected = null
        save(p)
    }

    private val saver = Dispatchers.IO.limitedParallelism(1)
    private fun save(p: Project) { viewModelScope.launch(saver) { store.save(p) } }

    /** How the project would be exported now. Null while videos are loading or missing. */
    fun plan(s: Settings): ExportPlan? {
        loaded // Read, so that screens notice when a file has been loaded.
        val p = project ?: return null
        if (p.clips.isEmpty() || p.clips.any { Probe.facts(it.uri)?.video == null }) return null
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

    fun addCaption() {
        val p = project ?: return
        val id = p.newId()
        val from = time.coerceAtMost(max(0, p.length - 1_000_000))
        val new = clampCaption(Caption(id, "Text", from, from + 3_000_000), p.length)
        // Not on top of a text that is seen at the same time.
        val taken = p.captions.filter { it.start < new.end && it.end > new.start }.map { it.y }
        val y = listOf(.8f, .65f, .5f, .35f, .2f).firstOrNull { y -> taken.none { abs(it - y) < .1f } } ?: new.y
        change { it.copy(captions = it.captions + new.copy(y = y)) }
        selected = id
        time = project!!.captions.last().start
    }

    fun addMusic(uri: Uri) {
        keepAccess(uri)
        viewModelScope.launch {
            try {
                val (media, name) = withContext(Dispatchers.IO) { Probe.read(getApplication(), uri.toString()) to Probe.name(getApplication(), uri) }
                if (media.sound == null) { note = Note("This file has no sound"); return@launch }
                change { it.copy(music = Music(uri.toString(), name.substringBeforeLast('.'), media.facts.length)) }
                selected = MUSIC
            } catch (e: Exception) { note = Note(ExportService.explain(e)) }
        }
    }

    companion object { const val MUSIC = -1L }
}

fun seconds(us: Long) = String.format(java.util.Locale.ROOT, "%.1f s", us / 1e6)
fun clock(us: Long): String {
    val t = max(0, us) / 100_000
    return if (t >= 36000) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", t / 36000, t / 600 % 60, t / 10 % 60)
    else String.format(java.util.Locale.ROOT, "%d:%02d.%d", t / 600, t / 10 % 60, t % 10)
}
