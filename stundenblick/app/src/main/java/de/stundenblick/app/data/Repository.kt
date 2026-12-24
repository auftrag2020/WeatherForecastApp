package de.stundenblick.app.data

import android.content.Context
import androidx.core.content.edit
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Meta
import de.stundenblick.app.model.Target
import de.stundenblick.app.model.Timetable
import de.stundenblick.app.net.Credentials
import de.stundenblick.app.net.LoginException
import de.stundenblick.app.net.ServerException
import de.stundenblick.app.net.Session
import de.stundenblick.app.net.Source
import de.stundenblick.app.net.UntisClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime

data class SyncState(val busy: Boolean = false, val lastSuccess: Long = 0, val error: String? = null, val loginNeeded: Boolean = false)

/** Holds the account and the downloaded timetable. Everything is readable offline. */
class Repository(
    private val context: Context,
    val settings: Settings,
    private val secrets: SecretStore,
    private val clientFor: (Credentials, Session) -> UntisClient = { c, s -> UntisClient(c, s) },
    private val now: () -> LocalDateTime = LocalDateTime::now,
) {
    private val sp = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "weeks")
    private val mutex = Mutex()

    private val _lessons = MutableStateFlow<Map<LocalDate, List<Lesson>>>(emptyMap())
    /** Raw lessons by the Monday of their week. */
    val weeks: StateFlow<Map<LocalDate, List<Lesson>>> = _lessons
    private val _sync = MutableStateFlow(SyncState(lastSuccess = sp.getLong("last", 0), error = sp.getString("error", null), loginNeeded = sp.getBoolean("blocked", false)))
    val sync: StateFlow<SyncState> = _sync
    private val _loggedIn = MutableStateFlow(sp.contains("target"))
    val loggedIn: StateFlow<Boolean> = _loggedIn

    var meta: Meta = sp.getString("meta", null)?.let { runCatching { Meta.fromJson(JSONObject(it)) }.getOrNull() } ?: Meta()
        private set
    val target: Target? get() = sp.getString("target", null)?.let { Target.fromJson(JSONObject(it)) }
    val isDemo get() = sp.getBoolean("demo", false)
    val accountName: String get() = sp.getString("name", "").orEmpty()

    init {
        val files = dir.listFiles().orEmpty()
        _lessons.value = files.mapNotNull { f ->
            runCatching {
                val a = JSONArray(f.readText())
                LocalDate.parse(f.name) to (0 until a.length()).map { Lesson.fromJson(a.getJSONObject(it)) }
            }.getOrNull()
        }.toMap()
    }

    // ---- Account ----

    /** Checks the login with WebUntis and stores it only when it works. */
    suspend fun login(cred: Credentials) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val client = clientFor(cred, Session())
            val m = client.meta()
            // Accounts without an own timetable start with the first class; another can be picked in the settings.
            val t = m.targets.firstOrNull() ?: client.classes(m, now().toLocalDate()).firstOrNull()
                ?: throw ServerException("Die Anmeldung klappt, aber für dieses Konto gibt es keinen Stundenplan.")
            clear()
            secrets.put("cred", cred.toJson().toString())
            secrets.put("session", client.session.toJson().toString())
            store(m, t, cred.user, demo = false)
        }
    }

    suspend fun startDemo() = mutex.withLock {
        clear()
        store(Demo.meta, Demo.meta.targets.first(), "Demo", demo = true)
    }

    private fun store(m: Meta, t: Target, name: String, demo: Boolean) {
        meta = m
        sp.edit {
            putString("meta", m.toJson().toString()); putString("target", t.toJson().toString())
            putString("name", name); putBoolean("demo", demo); putLong("metaAt", System.currentTimeMillis())
        }
        _loggedIn.value = true
    }

    suspend fun logout() = mutex.withLock { clear() }

    private fun clear() {
        settings.forgetColors()
        secrets.put("cred", null)
        secrets.put("session", null)
        sp.edit { clear() }
        dir.deleteRecursively()
        meta = Meta()
        _lessons.value = emptyMap()
        _sync.value = SyncState()
        _loggedIn.value = false
    }

    suspend fun selectTarget(t: Target) = mutex.withLock {
        dir.deleteRecursively()
        _lessons.value = emptyMap()
        sp.edit { putString("target", t.toJson().toString()); remove("source"); remove("seen") }
    }

    /** Own timetables plus every class the school shows to this account. */
    suspend fun availableTargets(): List<Target> = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (isDemo) return@withContext meta.targets
            val client = client() ?: return@withContext meta.targets
            meta.targets + try {
                client.classes(meta, now().toLocalDate())
            } catch (e: ServerException) {
                emptyList()
            } finally {
                keep(client)
            }
        }
    }

    private fun client(): UntisClient? {
        val cred = secrets.get("cred") ?: return null
        val session = secrets.get("session")?.let { runCatching { Session.fromJson(JSONObject(it)) }.getOrNull() } ?: Session()
        return clientFor(Credentials.fromJson(JSONObject(cred)), session)
    }

    private fun keep(client: UntisClient) = secrets.put("session", client.session.toJson().toString())

    // ---- Timetable ----

    /**
     * Downloads the weeks that the notifications and widgets need plus [extraWeek]. Returns true on success.
     * After a rejected login nothing is sent until the user logs in again, because WebUntis locks accounts.
     */
    suspend fun sync(extraWeek: LocalDate? = null): Boolean = mutex.withLock {
        val t = target ?: return@withLock false
        if (_sync.value.loginNeeded) return@withLock false
        _sync.value = _sync.value.copy(busy = true)
        val error: IOException? = try {
            withContext(Dispatchers.IO) { download(t, extraWeek) }
            null
        } catch (e: IOException) {
            e
        }
        val state = if (error == null) SyncState(lastSuccess = System.currentTimeMillis()) else SyncState(
            lastSuccess = _sync.value.lastSuccess, loginNeeded = error is LoginException,
            error = if (error is LoginException || error is ServerException) error.message else "Keine Verbindung zu WebUntis.",
        )
        sp.edit { putLong("last", state.lastSuccess); putString("error", state.error); putBoolean("blocked", state.loginNeeded) }
        _sync.value = state
        error == null
    }

    private fun download(t: Target, extraWeek: LocalDate?) {
        val today = now().toLocalDate()
        val monday = Timetable.monday(today)
        val fetched = mutableMapOf<LocalDate, List<Lesson>>()
        val client = if (isDemo) null else client() ?: throw LoginException("Bitte neu anmelden.")
        var names = emptyMap<String, String>()
        fun fetch(week: LocalDate) {
            if (week in fetched) return
            fetched[week] = if (client == null) Demo.lessons(week, week.plusDays(6), today) else {
                val known = sp.getString("source", null)?.let { Source.valueOf(it) }
                val (list, source) = client.lessons(t, meta, week, week.plusDays(6), known)
                if (known == null) sp.edit { putString("source", source.name) }
                list.map { it.withTeachers(names) }
            }
        }
        try {
            if (client != null && System.currentTimeMillis() - sp.getLong("metaAt", 0) > META_MAX_AGE) {
                val m = client.meta()
                meta = m
                sp.edit { putString("meta", m.toJson().toString()); putLong("metaAt", System.currentTimeMillis()) }
            }
            if (client != null) names = teacherNames(client)
            val last = Timetable.monday(today.plusDays(settings.daysAhead.toLong()))
            generateSequence(monday) { it.plusWeeks(1) }.takeWhile { it <= last }.forEach(::fetch)
            // During holidays look further ahead, so that the widget can show the first school day.
            var week = last
            while (week < monday.plusWeeks(HOLIDAY_WEEKS) && fetched.values.flatten().none { it.date >= today }) {
                week = week.plusWeeks(1)
                fetch(week)
            }
            extraWeek?.let(::fetch)
        } catch (e: ServerException) {
            // The school may have changed what it shows: probe all interfaces again next time.
            if (e.status != 429 && e.status < 500) sp.edit { remove("source"); remove("seen") }
            throw e
        } finally {
            client?.let(::keep)
        }
        dir.mkdirs()
        fetched.forEach { (w, list) ->
            val tmp = File(context.filesDir, "week.tmp")
            tmp.writeText(JSONArray(list.map { it.toJson() }).toString())
            tmp.renameTo(File(dir, w.toString()))
        }
        settings.numberSubjects(fetched.values.flatten().map { it.subjectKey })
        val keepFrom = monday.minusWeeks(4)
        dir.listFiles().orEmpty().filter { LocalDate.parse(it.name) < keepFrom }.forEach { it.delete() }
        _lessons.value = _lessons.value.filterKeys { it >= keepFrom || it in fetched } + fetched
    }

    /** Asks once a day. Names are an extra, so a failure never stops the timetable. */
    private fun teacherNames(client: UntisClient): Map<String, String> {
        val known = JSONObject(sp.getString("teachers", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
        if (System.currentTimeMillis() - sp.getLong("teachersAt", 0) <= META_MAX_AGE) return known
        val new = try {
            // Renews the session first if necessary. A wrong login ends the sync here instead of being tried twice.
            client.meta()
            client.teachers().ifEmpty { known }
        } catch (e: ServerException) {
            known
        }
        sp.edit { putString("teachers", JSONObject(new).toString()); putLong("teachersAt", System.currentTimeMillis()) }
        return new
    }

    /** What the user wants to see: without hidden subjects, sorted, and with double lessons joined. */
    fun visible(merge: Boolean = settings.mergeDoubles, cancelled: Boolean = true): List<Lesson> {
        val prefs = settings.subjects()
        val list = _lessons.value.values.flatten().filter { prefs[it.subjectKey]?.hidden != true && (cancelled || !it.cancelled) }
        return if (merge) Timetable.merge(list) else list.sortedWith(compareBy({ it.date }, { !it.allDay }, { it.start }))
    }

    /** State of the change detector, see ChangeDetector. */
    var seen: String?
        get() = sp.getString("seen", null)
        set(v) = sp.edit { putString("seen", v) }

    private companion object {
        const val META_MAX_AGE = 24 * 3600_000L
        const val HOLIDAY_WEEKS = 7L
    }
}
