package de.stundenblick.app.data

import de.stundenblick.app.model.Elem
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Meta
import de.stundenblick.app.model.Slot
import de.stundenblick.app.model.Target
import java.time.LocalDate
import java.time.LocalTime

/** A made-up timetable to try the app and the widgets without a WebUntis account. */
object Demo {
    private val slots = listOf("08:00", "08:50", "09:50", "10:40", "11:40", "12:30", "14:00", "14:50")
        .mapIndexed { i, s -> LocalTime.parse(s).let { Slot(i + 1, it, it.plusMinutes(45)) } }

    val meta = Meta(slots = slots, targets = listOf(Target("STUDENT", 1, "Demo-Stundenplan", true)))

    private val subjects = mapOf(
        "M" to Triple(Elem("M", "Mathematik"), Elem("BER", "Anna Berger"), Elem("R204", "Raum 204")),
        "D" to Triple(Elem("D", "Deutsch"), Elem("KLE", "Jonas Klein"), Elem("R112", "Raum 112")),
        "E" to Triple(Elem("E", "Englisch"), Elem("WAL", "Emily Walker"), Elem("R115", "Raum 115")),
        "BIO" to Triple(Elem("BIO", "Biologie"), Elem("SOM", "Petra Sommer"), Elem("BIO1", "Biologiesaal")),
        "PH" to Triple(Elem("PH", "Physik"), Elem("NEU", "David Neumann"), Elem("PH2", "Physiksaal")),
        "G" to Triple(Elem("G", "Geschichte"), Elem("HAR", "Ines Hartmann"), Elem("R208", "Raum 208")),
        "SP" to Triple(Elem("SP", "Sport"), Elem("LAN", "Tobias Lang"), Elem("TH", "Turnhalle")),
        "KU" to Triple(Elem("KU", "Kunst"), Elem("FAR", "Lea Farin"), Elem("KU1", "Kunstraum")),
        "INF" to Triple(Elem("INF", "Informatik"), Elem("BIT", "Murat Bittner"), Elem("PC1", "Computerraum 1")),
    )
    private val week = listOf("M M D E BIO G", "D D PH PH SP SP", "E M BIO KU KU -", "G M E D INF INF", "PH D M E - -")

    fun lessons(from: LocalDate, to: LocalDate, today: LocalDate): List<Lesson> =
        generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.filter { it.dayOfWeek.value <= 5 }.flatMap { day ->
            week[day.dayOfWeek.value - 1].split(" ").mapIndexedNotNull { i, key ->
                val (su, te, ro) = subjects[key] ?: return@mapIndexedNotNull null
                val base = Lesson(
                    "demo-$day-$i", day.atTime(slots[i].start), day.atTime(slots[i].end),
                    listOf(su), listOf(te), listOf(ro), listOf(Elem("9b", "Klasse 9b")),
                )
                change(base, day.dayOfWeek.value, i).takeIf { day >= today } ?: base
            }
        }.toList()

    private fun change(l: Lesson, day: Int, i: Int): Lesson = when (day to i) {
        1 to 2 -> l.copy(kinds = setOf(Kind.SUBSTITUTION), oldTeachers = l.teachers, teachers = listOf(Elem("VOG", "Karin Vogel")), info = "Aufgaben im Heft S. 42")
        1 to 5, 3 to 0, 4 to 0 -> l.copy(kinds = setOf(Kind.CANCELLED), info = "Lehrkraft erkrankt")
        2 to 2, 2 to 3 -> l.copy(kinds = setOf(Kind.ROOM), oldRooms = l.rooms, rooms = listOf(Elem("R301", "Raum 301")))
        3 to 1 -> l.copy(kinds = setOf(Kind.EXAM), info = "Klassenarbeit: Lineare Funktionen")
        4 to 2 -> l.copy(kinds = setOf(Kind.ROOM), oldRooms = l.rooms, rooms = listOf(Elem("R014", "Raum 014")))
        5 to 0 -> l.copy(kinds = setOf(Kind.CANCELLED))
        5 to 2 -> l.copy(kinds = setOf(Kind.SUBSTITUTION, Kind.ROOM), oldTeachers = l.teachers, teachers = listOf(Elem("KLE", "Jonas Klein")), oldRooms = l.rooms, rooms = listOf(Elem("R112", "Raum 112")))
        else -> l
    }
}
