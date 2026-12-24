package de.stundenblick.app

import de.stundenblick.app.FakeUntis.Companion.entry
import de.stundenblick.app.data.Settings
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Timetable
import de.stundenblick.app.net.Credentials
import de.stundenblick.app.net.LoginException
import de.stundenblick.app.net.ServerException
import de.stundenblick.app.net.Source
import de.stundenblick.app.net.Totp
import de.stundenblick.app.net.UntisClient
import de.stundenblick.app.net.UntisParser
import de.stundenblick.app.notify.ChangeDetector
import de.stundenblick.app.ui.lanes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

private val day: LocalDate = LocalDate.of(2027, 1, 11)

private fun parse(vararg e: JSONObject, status: String = "REGULAR") = UntisParser.entries(
    JSONObject().put("days", JSONArray(listOf(JSONObject().put("date", day.toString()).put("status", status).put("gridEntries", JSONArray(e.toList()))))),
)

class TotpTest {
    @Test fun `matches the RFC 6238 examples`() {
        val secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
        assertEquals(287082, Totp.code(secret, 59_000))
        assertEquals(81804, Totp.code(secret, 1111111109_000))
        assertEquals(5924, Totp.code(secret, 1234567890_000))
        assertEquals(279037, Totp.code(secret, 2000000000_000))
    }
}

class ParserTest {
    @Test fun `recognises every kind of change`() {
        val l = parse(
            entry(1, day, "08:00", "08:45", "M", "BER", "R1"),
            entry(2, day, "08:50", "09:35", "D", "KLE", "R1", status = "CANCELLED"),
            entry(3, day, "09:50", "10:35", "E", "VOG", "R1", status = "CHANGED", oldTeacher = "WAL"),
            entry(4, day, "10:40", "11:25", "PH", "NEU", "R9", status = "CHANGED", oldRoom = "PH2"),
            entry(5, day, "11:40", "12:25", "G", "", "R1", status = "CHANGED", oldTeacher = "HAR"),
            entry(6, day, "12:30", "13:15", "M", "BER", "R1", type = "EXAM"),
            entry(7, day, "14:00", "14:45", "KU", "FAR", "R1", text = "Bitte Pinsel mitbringen"),
        )!!
        assertEquals(
            listOf(setOf(), setOf(Kind.CANCELLED), setOf(Kind.SUBSTITUTION), setOf(Kind.ROOM), setOf(Kind.SUBSTITUTION), setOf(Kind.EXAM), setOf(Kind.OTHER)),
            l.map { it.kinds },
        )
        assertEquals("VOG", l[2].teacherText(false))
        assertEquals("WAL", l[2].oldTeachers.single().short)
        assertEquals("Bitte Pinsel mitbringen", l[6].info)
        assertEquals("", l[0].info)
        assertEquals(l, l.map { Lesson.fromJson(JSONObject(it.toJson().toString())) })
    }

    @Test fun `own class removed counts as cancelled`() {
        val e = entry(1, day, "08:00", "08:45", "M", "BER", "R1", status = "CHANGED")
        e.put("position4", JSONArray("""[{"current":null,"removed":{"type":"CLASS","status":"REMOVED","shortName":"9b","longName":"9b","displayName":"9b"}}]"""))
        assertTrue(parse(e)!!.single().cancelled)
    }

    @Test fun `reports a timetable that is not released`() = assertNull(parse(status = "NOT_ALLOWED"))

    @Test fun `reads the QR code and keeps a plus in the user name`() {
        val c = Credentials.fromQr("untis://setschool?url=https://abc.webuntis.com&school=gym%20nord&user=max+1&key=ABC234&schoolNumber=1")!!
        assertEquals(Credentials("abc.webuntis.com", "gym nord", "max+1", key = "ABC234"), c)
        assertNull(Credentials.fromQr("https://example.com"))
        assertNull(Credentials.fromQr("untis://setschool?url=a.webuntis.com&school=x"))
    }

    @Test fun `reads the school search`() {
        val s = UntisClient.parseSchools(JSONObject("""{"result":{"size":1,"schools":[{"server":"abc.webuntis.com","displayName":"Gym Nord","loginName":"gym-nord","schoolId":1,"address":"12345 Ort","serverUrl":"https://abc.webuntis.com/WebUntis/?school=gym-nord"}]}}"""))
        assertEquals("abc.webuntis.com", s.single().server)
        assertThrows(ServerException::class.java) { UntisClient.parseSchools(JSONObject("""{"error":{"code":-6003,"message":"too many results"}}""")) }
    }
}

class ClientTest {
    private fun client(f: FakeUntis, password: String = "geheim", key: String = "") = UntisClient(Credentials("x", "schule", "max", password, key), baseUrl = f.url)

    @Test fun `logs in with a password and loads the timetable`() = FakeUntis().use { f ->
        f.days[day] = listOf(entry(1, day, "08:00", "08:45", "M", "BER", "R1"))
        val c = client(f)
        val m = c.meta()
        assertEquals("Max Muster", m.targets.single().name)
        assertEquals("Weihnachtsferien", m.holidayOn(LocalDate.of(2026, 12, 24))?.name)
        val (lessons, source) = c.lessons(m.targets.single(), m, day, day.plusDays(6))
        assertEquals(Source.MY_TIMETABLE, source)
        assertEquals("1.", m.slotLabel(lessons.single()))
        assertTrue(f.requests.any { "resourceType=STUDENT&resources=77" in it && "format=2" in it })
        assertEquals(1, f.logins)
        // A saved session continues without another login.
        val again = UntisClient(Credentials("x", "schule", "max", "geheim"), c.session, f.url)
        again.lessons(m.targets.single(), m, day, day, source)
        assertEquals(1, f.logins)
        // An expired session logs in once more by itself.
        f.session = "S2"; f.token = "T2"
        assertEquals(1, again.lessons(m.targets.single(), m, day, day, source).first.size)
        assertEquals(2, f.logins)
    }

    @Test fun `logs in with the QR key`() = FakeUntis().use { f -> assertEquals(1, client(f, "", FakeUntis.KEY).meta().targets.size) }

    @Test fun `says when the password or key is wrong`() = FakeUntis().use { f ->
        assertThrows(LoginException::class.java) { client(f, "falsch").meta() }
        assertEquals(1, f.logins)
        assertThrows(LoginException::class.java) { client(f, "", "GEZDGNBV").meta() }
        Unit
    }

    @Test fun `uses the older interface when the school blocks the new one`() = FakeUntis().use { f ->
        f.restAllowed = false
        val c = client(f)
        val m = c.meta()
        val (l, source) = c.lessons(m.targets.single(), m, day, day.plusDays(6))
        assertEquals(Source.RPC, source)
        assertEquals(listOf(setOf(Kind.SUBSTITUTION), setOf(Kind.CANCELLED)), l.map { it.kinds })
        assertEquals("BER", l[0].oldTeachers.single().short)
        f.serverError = true
        assertThrows(ServerException::class.java) { c.lessons(m.targets.single(), m, day, day) }
        Unit
    }
}

class ChangeTest {
    private val now = day.minusDays(1).atTime(12, 0)
    private fun detect(state: String?, l: List<Lesson>, days: Long = 7) = ChangeDetector.detect(state, l, now, now.toLocalDate().plusDays(days))
    private val plain = parse(entry(1, day, "08:00", "08:45", "M", "BER", "R1"))!!
    private val cancelled = parse(entry(1, day, "08:00", "08:45", "M", "BER", "R1", status = "CANCELLED"))!!

    @Test fun `first sync is silent and each change is reported once`() {
        val (none, s0) = detect(null, cancelled)
        assertTrue(none.isEmpty())
        assertTrue(detect(s0, cancelled).first.isEmpty())
        val (_, s1) = detect(null, plain)
        val (c, s2) = detect(s1, cancelled)
        assertEquals(setOf(Kind.CANCELLED), c.single().kinds)
        assertTrue(detect(s2, cancelled).first.isEmpty())
        assertTrue(detect(s2, plain).first.single().backToNormal)
    }

    @Test fun `finds substitution, room and time changes even without a flag from WebUntis`() {
        val (_, s) = detect(null, plain)
        assertEquals(setOf(Kind.SUBSTITUTION), detect(s, parse(entry(1, day, "08:00", "08:45", "M", "VOG", "R1", status = "CHANGED", oldTeacher = "BER"))!!).first.single().kinds)
        assertEquals(setOf(Kind.ROOM), detect(s, parse(entry(1, day, "08:00", "08:45", "M", "BER", "R2"))!!).first.single().kinds)
        val moved = detect(s, parse(entry(1, day, "10:00", "10:45", "M", "BER", "R1"))!!).first.single()
        assertEquals(setOf(Kind.OTHER), moved.kinds)
        assertEquals(8, moved.previousStart!!.hour)
    }

    @Test fun `reports a cancellation when its day comes into view`() {
        val (_, s) = detect(null, cancelled, days = 0)
        assertEquals(1, detect(s, cancelled).first.size)
    }

    @Test fun `a new id for the same lesson is no news`() {
        val (_, s) = detect(null, cancelled)
        assertTrue(detect(s, cancelled.map { it.copy(id = "99") }).first.isEmpty())
    }
}

class TimetableTest {
    @Test fun `joins double lessons but not lessons with different changes`() {
        val a = parse(entry(1, day, "08:00", "08:45", "M", "BER", "R1"), entry(2, day, "08:50", "09:35", "M", "BER", "R1"), entry(3, day, "09:35", "10:20", "M", "BER", "R1", status = "CANCELLED"))!!
        val m = Timetable.merge(a)
        assertEquals(2, m.size)
        assertEquals(LocalTime.of(9, 35), m[0].end.toLocalTime())
    }

    @Test fun `moves on to the next school day after the last lesson`() {
        val a = parse(entry(1, day, "08:00", "08:45", "M", "BER", "R1"))!!
        assertEquals(day, Timetable.dayToShow(a, day.minusDays(18).atTime(9, 0)))
        assertEquals(day, Timetable.dayToShow(a, day.atTime(8, 30)))
        assertEquals(day.plusDays(1), Timetable.dayToShow(a + a[0].copy(start = day.plusDays(1).atTime(8, 0), end = day.plusDays(1).atTime(9, 0)), day.atTime(8, 45)))
    }

    @Test fun `overlapping lessons get their own lanes`() {
        val a = parse(entry(1, day, "08:00", "09:30", "M", "BER", "R1"), entry(2, day, "08:45", "09:30", "D", "KLE", "R1"), entry(3, day, "09:30", "10:00", "E", "WAL", "R1"))!!
        assertEquals(listOf(0 to 2, 1 to 2, 0 to 1), lanes(a).map { it.second to it.third })
    }

    @Test fun `lessons at the same time belong together`() {
        val a = parse(
            entry(1, day, "07:40", "08:25", "REL", "BER", "R1", "CANCELLED"), entry(2, day, "07:40", "08:25", "ETH", "KLE", "R2"),
            entry(3, day, "08:30", "10:00", "M", "WAL", "R1"), entry(4, day, "09:15", "10:00", "D", "VOG", "R3"), entry(5, day, "10:00", "10:45", "E", "WAL", "R1"),
        )!!
        assertEquals(listOf(listOf("ETH", "REL"), listOf("M", "D"), listOf("E")), Timetable.parallel(a).map { g -> g.map { it.subjectKey } })
    }

    @Test fun `quiet hours cross midnight`() {
        assertTrue(Settings.inRange(LocalTime.of(23, 0), LocalTime.of(22, 0), LocalTime.of(6, 0)))
        assertTrue(!Settings.inRange(LocalTime.of(6, 0), LocalTime.of(22, 0), LocalTime.of(6, 0)))
    }
}
