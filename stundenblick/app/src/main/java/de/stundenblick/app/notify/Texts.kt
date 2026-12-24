package de.stundenblick.app.notify

import de.stundenblick.app.data.Settings
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Meta
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** All wording that describes lessons, in one place for the app, the widgets and the notifications. */
object Texts {
    private val time = DateTimeFormatter.ofPattern("HH:mm")
    private val shortDay = DateTimeFormatter.ofPattern("EE d.M.", Locale.GERMAN)
    private val longDay = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)

    fun time(l: Lesson) = if (l.allDay) "Ganztägig" else "${time.format(l.start)}–${time.format(l.end)}"
    fun clock(t: java.time.temporal.TemporalAccessor): String = time.format(t)
    fun longDay(d: LocalDate): String = longDay.format(d)
    fun shortDay(d: LocalDate): String = shortDay.format(d)

    fun day(d: LocalDate, today: LocalDate) = when (d) {
        today -> "Heute"
        today.plusDays(1) -> "Morgen"
        else -> shortDay(d)
    }

    fun subject(l: Lesson, s: Settings, long: Boolean = s.longSubject) =
        s.subjects()[l.subjectKey]?.name?.ifBlank { null } ?: l.subjectText(long)

    fun title(c: Change, s: Settings): String {
        val name = subject(c.lesson, s)
        if (c.backToNormal) return if (Kind.CANCELLED in c.kinds) "$name findet doch statt" else "$name wieder wie geplant"
        val room = c.lesson.roomText(false)
        return when (c.kinds.minByOrNull { it.ordinal }) {
            Kind.CANCELLED -> "$name entfällt"
            Kind.EXAM -> "Prüfung in $name"
            Kind.SUBSTITUTION -> if (Kind.ROOM in c.kinds) "$name: Vertretung und Raumänderung" else "$name: Vertretung"
            Kind.ROOM -> if (room.isEmpty()) "$name: Raumänderung" else "$name jetzt in $room"
            Kind.ADDED -> "$name: Zusatzstunde"
            Kind.EVENT -> "Termin: $name"
            Kind.OTHER -> if (c.previousStart != null) "$name verschoben" else "$name: Änderung"
            Kind.INFO, null -> "$name: neue Info"
        }
    }

    fun body(c: Change, m: Meta, today: LocalDate): String {
        val l = c.lesson
        val first = listOf("${day(l.date, today)}, ${slotAndTime(l, m)}", c.previousStart?.let { "vorher ${if (it.toLocalDate() == l.date) "" else shortDay(it.toLocalDate()) + " "}${clock(it)} Uhr" }).filterNotNull().joinToString(" · ")
        return listOf(first, differences(l), l.info).filter { it.isNotBlank() }.joinToString("\n")
    }

    fun slotAndTime(l: Lesson, m: Meta): String {
        val slot = m.slotLabel(l)
        return if (slot.isEmpty()) time(l) else "$slot Stunde (${time(l)})"
    }

    /** "Vogel statt Berger · R301 statt PH2", or "" when nothing was replaced. */
    fun differences(l: Lesson): String {
        if (l.cancelled) return ""
        val parts = mutableListOf<String>()
        if (l.oldSubjects.isNotEmpty() && l.subjects.isNotEmpty()) parts += "${l.subjects.joinToString { it.text(true) }} statt ${l.oldSubjects.joinToString { it.text(true) }}"
        if (l.oldTeachers.isNotEmpty()) {
            val old = l.oldTeachers.joinToString { it.text(true) }
            parts += if (l.teachers.isEmpty()) "$old fällt aus, kein Ersatz eingetragen" else "${l.teachers.joinToString { it.text(true) }} statt $old"
        }
        if (l.oldRooms.isNotEmpty()) {
            val old = l.oldRooms.joinToString { it.text(false) }
            parts += if (l.rooms.isEmpty()) "nicht in $old" else "${l.rooms.joinToString { it.text(false) }} statt $old"
        }
        return parts.joinToString(" · ")
    }

    fun daySummary(lessons: List<Lesson>): String {
        val real = lessons.filter { !it.cancelled && !it.allDay }
        if (real.isEmpty()) return "Kein Unterricht"
        val counts = lessons.flatMap { l -> l.kinds.filter { it != Kind.INFO && it != Kind.EVENT } }.groupingBy { it }.eachCount()
        val range = "${clock(real.minOf { it.start })}–${clock(real.maxOf { it.end })} Uhr"
        return (listOf(range) + counts.entries.sortedBy { it.key.ordinal }.map { "${it.value}× ${it.key.label}" }).joinToString(" · ")
    }
}
