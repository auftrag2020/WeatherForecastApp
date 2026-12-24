package de.stundenblick.app.net

import de.stundenblick.app.model.Elem
import de.stundenblick.app.model.Holiday
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Meta
import de.stundenblick.app.model.Slot
import de.stundenblick.app.model.Target
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Reads WebUntis answers. WebUntis publishes no contract for these, so everything optional is
 * treated as optional and unknown values are ignored instead of failing.
 */
object UntisParser {
    private val PLACEHOLDERS = setOf("---", "???", "-", "?")

    fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    /** optString returns the text "null" for JSON null on Android. */
    fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key).trim()

    // ---- Current REST interface: timetable/entries ----

    /** Lessons, or null when WebUntis does not let this account see the timetable. */
    fun entries(json: JSONObject): List<Lesson>? {
        val days = objects(json.getJSONArray("days"))
        if (days.isNotEmpty() && days.all { it.str("status").startsWith("NOT_ALLOWED") }) return null
        return days.flatMap { day ->
            val date = LocalDate.parse(day.getString("date").take(10))
            objects(day.optJSONArray("gridEntries")).mapNotNull { entry(it, date, false) } +
                objects(day.optJSONArray("dayEntries")).mapNotNull { entry(it, date, true) }
        }.let(::uniqueIds)
    }

    /** A period id normally occurs once. If not, the time tells the lessons apart. */
    private fun uniqueIds(lessons: List<Lesson>): List<Lesson> {
        val count = lessons.groupingBy { it.id }.eachCount()
        return lessons.map { if (count.getValue(it.id) > 1) it.copy(id = "${it.id}@${it.start}") else it }.distinctBy { it.id }
    }

    private fun entry(o: JSONObject, date: LocalDate, allDay: Boolean): Lesson? {
        val duration = o.optJSONObject("duration")
        val start = duration?.str("start")?.let(::dateTime) ?: if (allDay) date.atStartOfDay() else return null
        val end = duration?.str("end")?.let(::dateTime) ?: if (allDay) date.atTime(23, 59) else return null
        val cur = mutableMapOf<String, MutableList<Elem>>()
        val old = mutableMapOf<String, MutableList<Elem>>()
        val flagged = mutableSetOf<String>()
        for (n in 1..7) for (p in objects(o.optJSONArray("position$n"))) {
            val c = p.optJSONObject("current")
            val r = p.optJSONObject("removed")
            c?.let { e -> elem(e)?.let { cur.getOrPut(e.str("type")) { mutableListOf() } += it } }
            r?.let { e -> elem(e)?.let { old.getOrPut(e.str("type")) { mutableListOf() } += it } }
            if (r != null) flagged += r.str("type")
            if (c != null && c.str("status").uppercase() in setOf("ADDED", "SUBSTITUTED", "CHANGED")) flagged += c.str("type")
        }
        val status = o.str("status").uppercase()
        val type = o.str("type").uppercase()
        val substitution = o.str("substitutionText")
        val texts = listOf(substitution, o.str("lessonInfo"), o.str("notesAll")) +
            objects(o.optJSONArray("texts")).map { it.str("text") } +
            cur["INFO"].orEmpty().map { it.text(true) }
        // The own class was taken out of the lesson and none is left: it takes place without you.
        val classRemoved = "CLASS" in old && "CLASS" !in cur
        val kinds = kinds(
            cancelled = status.startsWith("CANCEL") || classRemoved,
            exam = "EXAM" in type, event = type == "EVENT" || allDay,
            added = status.startsWith("ADD"),
            teacher = "TEACHER" in flagged || "SUBJECT" in flagged, room = "ROOM" in flagged,
            other = status !in setOf("", "REGULAR") || substitution.isNotEmpty(),
            info = texts.any { it.isNotBlank() },
        )
        val ids = o.optJSONArray("ids")?.let { a -> (0 until a.length()).map { a.optLong(it) }.sorted() }.orEmpty()
        return Lesson(
            id = if (ids.isNotEmpty()) ids.joinToString("_") else "$date-$start-$end-${cur["SUBJECT"]}-$texts",
            start = start, end = end,
            subjects = cur["SUBJECT"].orEmpty(), teachers = cur["TEACHER"].orEmpty(),
            rooms = cur["ROOM"].orEmpty(), classes = cur["CLASS"].orEmpty(),
            oldSubjects = old["SUBJECT"].orEmpty(), oldTeachers = old["TEACHER"].orEmpty(), oldRooms = old["ROOM"].orEmpty(),
            kinds = kinds, info = joinTexts(texts), color = color(o.str("color")), allDay = allDay,
        )
    }

    private fun elem(o: JSONObject): Elem? {
        val short = o.str("shortName").ifEmpty { o.str("displayName") }
        val long = o.str("longName").ifEmpty { o.str("displayName") }
        return Elem(short, long).takeUnless { (short.isEmpty() && long.isEmpty()) || short in PLACEHOLDERS }
    }

    private fun kinds(
        cancelled: Boolean, exam: Boolean, event: Boolean, added: Boolean,
        teacher: Boolean, room: Boolean, other: Boolean, info: Boolean,
    ): Set<Kind> {
        if (cancelled) return setOf(Kind.CANCELLED)
        val k = buildSet {
            if (exam) add(Kind.EXAM)
            if (teacher) add(Kind.SUBSTITUTION)
            if (room) add(Kind.ROOM)
            if (added) add(Kind.ADDED)
            if (event) add(Kind.EVENT)
        }
        return when {
            k.isNotEmpty() -> k
            other -> setOf(Kind.OTHER)
            info -> setOf(Kind.INFO)
            else -> k
        }
    }

    private fun joinTexts(texts: List<String>) = texts
        .map { it.replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("<[^>]*>"), "").replace("&nbsp;", " ").replace("&amp;", "&").trim() }
        .filter { it.isNotEmpty() }.distinct().joinToString("\n")

    private fun dateTime(s: String): LocalDateTime? = runCatching { LocalDateTime.parse(s.take(16)) }.getOrNull()

    fun color(s: String): Int? {
        val hex = s.removePrefix("#")
        if (!hex.matches(Regex("[0-9a-fA-F]{6}|[0-9a-fA-F]{8}"))) return null
        return (hex.takeLast(6).toLong(16) or 0xff000000).toInt()
    }

    // ---- Older JSON-RPC interface: getTimetable ----

    fun rpcTimetable(a: JSONArray): List<Lesson> = uniqueIds(objects(a).map(::rpcLesson))

    private fun rpcLesson(o: JSONObject): Lesson {
        val date = untisDate(o.getInt("date"))
        val start = date.atTime(untisTime(o.getInt("startTime")))
        val end = date.atTime(untisTime(o.getInt("endTime")))
        val code = o.str("code")
        val subst = o.str("substText")
        val texts = listOf(subst, o.str("info"), o.str("lstext"))
        fun changed(key: String) = objects(o.optJSONArray(key)).any { it.optLong("orgid") != 0L }
        return Lesson(
            id = o.optLong("id").toString(), start = start, end = end,
            subjects = rpc(o, "su"), teachers = rpc(o, "te"), rooms = rpc(o, "ro"), classes = rpc(o, "kl"),
            oldSubjects = rpcOld(o, "su"), oldTeachers = rpcOld(o, "te"), oldRooms = rpcOld(o, "ro"),
            kinds = kinds(
                cancelled = code == "cancelled", exam = o.str("lstype") == "ex", event = false, added = false,
                teacher = changed("te") || changed("su"), room = changed("ro"),
                other = code == "irregular" || subst.isNotEmpty(), info = texts.any { it.isNotEmpty() },
            ),
            info = joinTexts(texts),
        )
    }

    private fun rpc(o: JSONObject, key: String) = objects(o.optJSONArray(key)).mapNotNull {
        Elem(it.str("name"), it.str("longname").ifEmpty { it.str("name") }).takeUnless { e -> e.short.isEmpty() || e.short in PLACEHOLDERS }
    }

    private fun rpcOld(o: JSONObject, key: String) = objects(o.optJSONArray(key)).mapNotNull { e ->
        e.str("orgname").takeIf { it.isNotEmpty() }?.let { Elem(it, it) }
    }

    fun untisDate(v: Int): LocalDate = LocalDate.of(v / 10000, v / 100 % 100, v % 100)
    fun untisTime(v: Int): LocalTime = LocalTime.of((v / 100).coerceIn(0, 23), v % 100)

    // ---- School data ----

    fun meta(app: JSONObject, menu: JSONObject?, grid: JSONObject?): Meta {
        val year = app.optJSONObject("currentSchoolYear")
        val user = app.optJSONObject("user")
        val roles = user?.optJSONArray("roles")?.toString().orEmpty()
        val targets = mutableListOf<Target>()
        fun addMenu(o: JSONObject?) {
            val r = o?.optJSONObject("resource") ?: return
            targets += Target(o.str("type").ifEmpty { "STUDENT" }, r.getLong("id"), r.str("displayName").ifEmpty { r.str("shortName") }, true)
        }
        addMenu(menu?.optJSONObject("myTimetable"))
        objects(menu?.optJSONArray("dependents")).forEach(::addMenu)
        val students = objects(user?.optJSONArray("students")).map { Target("STUDENT", it.optLong("id"), it.str("displayName"), true) }
        targets += students
        val person = user?.optJSONObject("person")
        if (targets.isEmpty() && person != null) {
            targets += Target(if ("TEACHER" in roles) "TEACHER" else "STUDENT", person.optLong("id"), person.str("displayName"), true)
        }
        return Meta(
            tenantId = app.optJSONObject("tenant")?.str("id").orEmpty(),
            schoolYearId = year?.optLong("id") ?: 0,
            holidays = objects(app.optJSONArray("holidays")).mapNotNull {
                runCatching { Holiday(it.str("name"), LocalDate.parse(it.str("start").take(10)), LocalDate.parse(it.str("end").take(10))) }.getOrNull()
            },
            slots = objects(year?.optJSONObject("timeGrid")?.optJSONArray("units")).mapNotNull {
                runCatching { Slot(it.getInt("unitOfDay"), untisTime(it.getInt("startTime")), untisTime(it.getInt("endTime"))) }.getOrNull()
            }.sortedBy { it.start },
            targets = targets.filter { it.id > 0 }.distinctBy { it.type to it.id },
            formats = buildMap {
                for (t in listOf("student", "teacher", "class")) grid?.optInt("${t}Format")?.takeIf { it > 0 }?.let { put(t.uppercase(), it) }
            },
        )
    }

    /** "Anna Berger" by "BER". A short name that several people share is left out, because it could show the wrong person. */
    fun teachers(a: JSONArray?): Map<String, String> = objects(a).groupBy { it.str("name") }.mapNotNull { (short, all) ->
        val people = if (all.size > 1) all.filter { it.optBoolean("active") } else all
        val name = people.map { t ->
            listOf(t.str("firstName").ifEmpty { t.str("foreName") }, t.str("lastName").ifEmpty { t.str("longName") }).filter { it.isNotEmpty() }.joinToString(" ")
        }.distinct().singleOrNull().orEmpty()
        if (short.isEmpty() || name.isEmpty()) null else short to name
    }.toMap()

    fun classes(filter: JSONObject): List<Target> = objects(filter.optJSONArray("classes")).mapNotNull { it.optJSONObject("class") }
        .map { Target("CLASS", it.getLong("id"), it.str("displayName").ifEmpty { it.str("shortName") }, false) }
        .sortedBy { it.name }
}
