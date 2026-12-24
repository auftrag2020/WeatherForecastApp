package de.stundenblick.app.model

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** What is special about a lesson. The order is the priority used for titles, badges and colours. */
enum class Kind(val label: String) {
    CANCELLED("Entfall"),
    EXAM("Prüfung"),
    SUBSTITUTION("Vertretung"),
    ROOM("Raumänderung"),
    ADDED("Zusatzstunde"),
    EVENT("Termin"),
    OTHER("Änderung"),
    INFO("Info"),
}

/** A subject, teacher, room or class. */
data class Elem(val short: String, val long: String) {
    fun text(useLong: Boolean) = if (useLong) long.ifBlank { short } else short.ifBlank { long }
}

data class Lesson(
    val id: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val subjects: List<Elem>,
    val teachers: List<Elem>,
    val rooms: List<Elem>,
    val classes: List<Elem>,
    val oldSubjects: List<Elem> = emptyList(),
    val oldTeachers: List<Elem> = emptyList(),
    val oldRooms: List<Elem> = emptyList(),
    val kinds: Set<Kind> = emptySet(),
    val info: String = "",
    val color: Int? = null,
    val allDay: Boolean = false,
) {
    val date: LocalDate get() = start.toLocalDate()
    val cancelled get() = Kind.CANCELLED in kinds
    val mainKind: Kind? get() = kinds.minByOrNull { it.ordinal }

    /** Key under which the user's own colour, name etc. for this subject are stored. */
    val subjectKey: String
        get() = (subjects.ifEmpty { oldSubjects }).firstOrNull()?.short.orEmpty()

    fun subjectText(long: Boolean) = subjects.ifEmpty { oldSubjects }
        .joinToString(", ") { it.text(long) }
        .ifBlank { info.lineSequence().firstOrNull().orEmpty() }
        .ifBlank { if (Kind.EVENT in kinds) "Termin" else "Unterricht" }

    fun teacherText(long: Boolean) = teachers.ifEmpty { if (cancelled) oldTeachers else emptyList() }.joinToString(", ") { it.text(long) }
    fun roomText(long: Boolean) = rooms.ifEmpty { if (cancelled) oldRooms else emptyList() }.joinToString(", ") { it.text(long) }

    /** With the full names of the teachers, see UntisClient.teachers. */
    fun withTeachers(names: Map<String, String>): Lesson {
        fun List<Elem>.named() = map { e -> names[e.short]?.let { e.copy(long = it) } ?: e }
        return if (names.isEmpty()) this else copy(teachers = teachers.named(), oldTeachers = oldTeachers.named())
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("s", start.toString()).put("e", end.toString())
        .put("su", elems(subjects)).put("te", elems(teachers)).put("ro", elems(rooms)).put("kl", elems(classes))
        .put("osu", elems(oldSubjects)).put("ote", elems(oldTeachers)).put("oro", elems(oldRooms))
        .put("k", JSONArray(kinds.map { it.name })).put("i", info).put("ad", allDay)
        .apply { color?.let { put("c", it) } }

    companion object {
        private fun elems(list: List<Elem>) = JSONArray(list.map { JSONArray(listOf(it.short, it.long)) })
        private fun JSONObject.elems(key: String): List<Elem> {
            val a = optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).map { a.getJSONArray(it).let { e -> Elem(e.getString(0), e.getString(1)) } }
        }

        fun fromJson(o: JSONObject) = Lesson(
            id = o.getString("id"),
            start = LocalDateTime.parse(o.getString("s")),
            end = LocalDateTime.parse(o.getString("e")),
            subjects = o.elems("su"), teachers = o.elems("te"), rooms = o.elems("ro"), classes = o.elems("kl"),
            oldSubjects = o.elems("osu"), oldTeachers = o.elems("ote"), oldRooms = o.elems("oro"),
            kinds = o.getJSONArray("k").let { a -> (0 until a.length()).map { Kind.valueOf(a.getString(it)) }.toSet() },
            info = o.optString("i"),
            color = if (o.has("c")) o.getInt("c") else null,
            allDay = o.optBoolean("ad"),
        )
    }
}

data class Holiday(val name: String, val start: LocalDate, val end: LocalDate)
data class Slot(val number: Int, val start: LocalTime, val end: LocalTime)

/** Whose timetable is shown. [type] is STUDENT, TEACHER or CLASS. */
data class Target(val type: String, val id: Long, val name: String, val own: Boolean) {
    fun toJson(): JSONObject = JSONObject().put("t", type).put("id", id).put("n", name).put("o", own)

    companion object {
        fun fromJson(o: JSONObject) = Target(o.getString("t"), o.getLong("id"), o.getString("n"), o.getBoolean("o"))
    }
}

/** School data that rarely changes. */
data class Meta(
    val tenantId: String = "",
    val schoolYearId: Long = 0,
    val holidays: List<Holiday> = emptyList(),
    val slots: List<Slot> = emptyList(),
    val targets: List<Target> = emptyList(),
    val formats: Map<String, Int> = emptyMap(),
) {
    fun holidayOn(d: LocalDate) = holidays.firstOrNull { d >= it.start && d <= it.end }

    /** "3." or "3.–4." for a lesson, or "" when the school has no matching time grid. */
    fun slotLabel(l: Lesson): String {
        if (l.allDay) return ""
        val first = slots.firstOrNull { it.start == l.start.toLocalTime() } ?: return ""
        val last = slots.lastOrNull { it.end <= l.end.toLocalTime() && it.start >= first.start } ?: first
        return if (last.number > first.number) "${first.number}.–${last.number}." else "${first.number}."
    }

    fun toJson(): JSONObject = JSONObject()
        .put("tenant", tenantId).put("year", schoolYearId)
        .put("hol", JSONArray(holidays.map { JSONArray(listOf(it.name, it.start.toString(), it.end.toString())) }))
        .put("slots", JSONArray(slots.map { JSONArray(listOf(it.number, it.start.toString(), it.end.toString())) }))
        .put("targets", JSONArray(targets.map { it.toJson() }))
        .put("formats", JSONObject(formats))

    companion object {
        fun fromJson(o: JSONObject) = Meta(
            o.optString("tenant"), o.optLong("year"),
            o.getJSONArray("hol").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { h -> Holiday(h.getString(0), LocalDate.parse(h.getString(1)), LocalDate.parse(h.getString(2))) } } },
            o.getJSONArray("slots").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { h -> Slot(h.getInt(0), LocalTime.parse(h.getString(1)), LocalTime.parse(h.getString(2))) } } },
            o.getJSONArray("targets").let { a -> (0 until a.length()).map { Target.fromJson(a.getJSONObject(it)) } },
            o.getJSONObject("formats").let { f -> f.keys().asSequence().associateWith { k -> f.getInt(k) } },
        )
    }
}
