package de.stundenblick.app.notify

import de.stundenblick.app.model.Elem
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/** One thing to tell the user. [backToNormal] means that an earlier change was withdrawn. */
data class Change(val lesson: Lesson, val kinds: Set<Kind>, val backToNormal: Boolean = false, val previousStart: LocalDateTime? = null)

/**
 * Finds what is new since the last sync. It remembers a small fingerprint of every upcoming lesson, so
 * each change is reported once, including changes on days that only now come into view.
 */
object ChangeDetector {
    private data class Print(val kinds: Set<Kind>, val subject: String, val teacher: String, val room: String, val time: String, val info: String) {
        fun toJson() = JSONArray(listOf(kinds.joinToString(",") { it.name }, subject, teacher, room, time, info))

        companion object {
            fun of(l: Lesson) = Print(l.kinds, names(l.subjects), names(l.teachers), names(l.rooms), "${l.start}/${l.end.toLocalTime()}", l.info)
            fun fromJson(a: JSONArray) = Print(
                a.getString(0).split(",").filter { it.isNotEmpty() }.map { Kind.valueOf(it) }.toSet(),
                a.getString(1), a.getString(2), a.getString(3), a.getString(4), a.getString(5),
            )
            private fun names(e: List<Elem>) = e.map { it.short }.sorted().joinToString(",")
        }
    }

    /**
     * Compares [lessons] with [state] and returns the changes with the new state. Without a state (first
     * sync) nothing is reported. Lessons after [until] are left for later.
     */
    fun detect(state: String?, lessons: List<Lesson>, now: LocalDateTime, until: LocalDate): Pair<List<Change>, String> {
        val old = state?.let { s -> JSONObject(s).let { o -> o.keys().asSequence().associateWith { Print.fromJson(o.getJSONArray(it)) } } }
        val upcoming = lessons.filter { it.end > now && it.date <= until }
        val prints = upcoming.associate { it.id to Print.of(it) }
        val changes = if (old == null) emptyList() else {
            // WebUntis sometimes gives a lesson a new id. Its unchanged twin must not be reported again.
            val known = old.values.toSet()
            upcoming.mapNotNull { l ->
                val new = prints.getValue(l.id)
                val before = old[l.id]
                when {
                    before == new -> null
                    before != null -> compare(l, before, new)
                    new in known -> null
                    // Texts that a lesson had from the start are no news.
                    else -> (l.kinds - Kind.INFO).takeIf { it.isNotEmpty() }?.let { Change(l, it) }
                }
            }
        }
        return changes to JSONObject(prints.mapValues { it.value.toJson() }).toString()
    }

    private fun compare(l: Lesson, old: Print, new: Print): Change? {
        val wasCancelled = Kind.CANCELLED in old.kinds
        if (l.cancelled) return if (wasCancelled) null else Change(l, setOf(Kind.CANCELLED))
        val before = old.kinds - Kind.INFO
        val after = new.kinds - Kind.INFO
        if (before.isNotEmpty() && after.isEmpty()) return Change(l, before, backToNormal = true)
        val kinds = buildSet {
            // After a withdrawn cancellation everything that is still different matters.
            addAll(if (wasCancelled) after else after - before)
            if (old.subject != new.subject || old.teacher != new.teacher) if (!wasCancelled) add(Kind.SUBSTITUTION)
            if (old.room != new.room && !wasCancelled) add(Kind.ROOM)
            if (old.time != new.time) add(Kind.OTHER)
            if (old.info != new.info && new.info.isNotEmpty() && isEmpty()) add(Kind.INFO)
        }
        return if (kinds.isEmpty()) null
        else Change(l, kinds, previousStart = old.time.takeIf { it != new.time }?.let { LocalDateTime.parse(it.substringBefore('/')) })
    }
}
