package de.stundenblick.app.model

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** Pure timetable logic shared by the app, the widgets and the notifications. */
object Timetable {
    private const val MERGE_GAP_MINUTES = 10L

    /** Joins neighbouring lessons that only differ in time, such as double lessons. */
    fun merge(lessons: List<Lesson>): List<Lesson> {
        val out = mutableListOf<Lesson>()
        for (l in lessons.sortedWith(compareBy({ !it.allDay }, { it.start }, { it.end }))) {
            val i = out.indexOfLast { p ->
                !p.allDay && !l.allDay && p.date == l.date && p.end <= l.start &&
                    Duration.between(p.end, l.start).toMinutes() <= MERGE_GAP_MINUTES &&
                    p.copy(id = l.id, start = l.start, end = l.end, color = l.color) == l
            }
            if (i >= 0) out[i] = out[i].copy(end = l.end) else out += l
        }
        return out
    }

    /** Lessons that overlap in time belong together. The order stays chronological. */
    fun parallel(lessons: List<Lesson>): List<List<Lesson>> {
        val out = mutableListOf<MutableList<Lesson>>()
        for (l in lessons.sortedWith(compareBy({ !it.allDay }, { it.start }, { it.cancelled }, { it.end }))) {
            val group = out.lastOrNull()?.takeIf { g -> !l.allDay && !g.first().allDay && l.start < g.maxOf { it.end } }
            if (group != null) group += l else out += mutableListOf(l)
        }
        return out
    }

    fun current(lessons: List<Lesson>, now: LocalDateTime) =
        lessons.filter { !it.cancelled && !it.allDay && it.start <= now && it.end > now }.minByOrNull { it.start }

    fun next(lessons: List<Lesson>, now: LocalDateTime) =
        lessons.filter { !it.cancelled && !it.allDay && it.start > now }.minByOrNull { it.start }

    /** Today while there is still a lesson to come, otherwise the next day that has lessons. */
    fun dayToShow(lessons: List<Lesson>, now: LocalDateTime): LocalDate {
        val relevant = lessons.filter { !it.cancelled || it.date > now.toLocalDate() }
        return relevant.filter { if (it.allDay) it.date >= now.toLocalDate() else it.end > now }.minOfOrNull { it.date }
            ?: now.toLocalDate()
    }

    fun monday(d: LocalDate): LocalDate = d.minusDays((d.dayOfWeek.value - 1).toLong())
}
