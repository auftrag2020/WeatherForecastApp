package de.stundenblick.app

import de.stundenblick.app.net.Totp
import org.json.JSONArray
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalDate
import kotlin.concurrent.thread

/** A small WebUntis imitation on localhost with the login and timetable calls that the app uses. */
class FakeUntis : AutoCloseable {
    private val socket = ServerSocket(0)
    val url = "http://localhost:${socket.localPort}/WebUntis"
    val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
    var session = "S1"
    var token = "T1"
    var restAllowed = true
    var serverError = false
    var shareNames = true
    private var mobileSession = false
    val logins get() = requests.count { "authenticate" in it || "getUserData2017" in it }

    /** Grid entries by date. */
    val days = mutableMapOf<LocalDate, List<JSONObject>>()

    init {
        thread(isDaemon = true) { while (!socket.isClosed) runCatching { socket.accept() }.getOrNull()?.let { s -> thread(isDaemon = true) { s.use(::handle) } } }
    }

    private fun handle(s: Socket) {
        val input = s.getInputStream().buffered()
        fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }; return b.toString() }
        val (method, path) = line().split(" ")
        val headers = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = String(ByteArray(headers["content-length"]?.toInt() ?: 0).also { var o = 0; while (o < it.size) o += input.read(it, o, it.size - o) })
        requests += "$method $path $body"
        val (code, answer, cookie) = answer(path.removePrefix("/WebUntis/"), headers, body)
        val bytes = answer.toByteArray()
        s.getOutputStream().apply {
            write("HTTP/1.1 $code X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n${cookie?.let { "Set-Cookie: JSESSIONID=$it; Path=/WebUntis; HttpOnly\r\n" }.orEmpty()}\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }

    private fun answer(path: String, headers: Map<String, String>, body: String): Triple<Int, String, String?> {
        fun ok(o: Any) = Triple(200, o.toString(), null as String?)
        fun error(code: Int) = ok(JSONObject().put("error", JSONObject().put("code", code).put("message", "x")))
        val signedIn = headers["cookie"].orEmpty().contains("JSESSIONID=$session")
        if (serverError) return Triple(503, "", null)
        if (path.startsWith("jsonrpc")) {
            val o = JSONObject(body)
            return when (o.getString("method")) {
                "authenticate" -> o.getJSONObject("params").let {
                    if (it.getString("password") != "geheim") error(-8504)
                    else Triple(200, JSONObject().put("result", JSONObject().put("sessionId", session).put("personId", 77).put("personType", 5).put("klasseId", 3)).toString(), session)
                }
                "getUserData2017" -> o.getJSONArray("params").getJSONObject(0).getJSONObject("auth").let {
                    if (it.getInt("otp") != Totp.code(KEY, it.getLong("clientTime"))) error(-8504) else Triple(200, JSONObject().put("result", JSONObject().put("masterData", JSONObject().put("teachers", JSONArray(TEACHERS)))).toString(), "MOBILE".takeIf { mobileSession } ?: session)
                }
                "getAppSharedSecret" -> o.getJSONArray("params").getJSONObject(0).let {
                    if (!shareNames) error(-8509) else if (it.getString("password") != "geheim") error(-8504) else { mobileSession = true; ok(JSONObject().put("result", KEY)) }
                }
                "getTimetable" -> if (!signedIn) error(-8520) else ok(JSONObject().put("result", JSONArray(RPC)))
                else -> error(-32601)
            }
        }
        if (path == "api/token/new") return if (signedIn) Triple(200, token, null) else Triple(302, "", null)
        if (headers["authorization"] != "Bearer $token") return Triple(401, "", null)
        return when {
            path.startsWith("api/rest/view/v1/app/data") -> ok(APP_DATA)
            path.startsWith("api/rest/view/v1/timetable/menu") -> ok("""{"myTimetable":{"type":"STUDENT","resource":{"id":77,"shortName":"MaxM","longName":"Max Muster","displayName":"Max Muster"},"imageUrl":null},"dependents":[],"availableTimetables":[]}""")
            path.startsWith("api/rest/view/v1/timetable/grid") -> ok("""{"studentFormat":2,"classFormat":1}""")
            path.startsWith("api/rest/view/v1/timetable/filter") -> ok("""{"classes":[{"class":{"id":3,"shortName":"9b","longName":"9b","displayName":"9b"}}]}""")
            !restAllowed -> Triple(403, "{}", null)
            path.startsWith("api/rest/view/v1/timetable/entries") -> {
                check(headers["tenant-id"] == "4711" && headers["x-webuntis-api-school-year-id"] == "12")
                val from = LocalDate.parse(path.substringAfter("start=").take(10))
                ok(JSONObject().put("format", 2).put("errors", JSONArray()).put("days", JSONArray((0L..6L).map { from.plusDays(it) }.map { d ->
                    JSONObject().put("date", d.toString()).put("status", if (d in days) "REGULAR" else "NO_DATA").put("dayEntries", JSONArray()).put("gridEntries", JSONArray(days[d].orEmpty()))
                })))
            }
            else -> Triple(404, "{}", null)
        }
    }

    override fun close() = socket.close()

    companion object {
        const val KEY = "JBSWY3DPEHPK3PXP"
        const val TEACHERS = """[{"id":1,"name":"BER","firstName":"Anna","lastName":"Berger","active":true},{"id":2,"name":"KLE","firstName":"","lastName":"Klein","active":true},
            {"id":3,"name":"VOG","firstName":"Alt","lastName":"Vogel","active":false},{"id":4,"name":"VOG","firstName":"Karin","lastName":"Vogel","active":true},
            {"id":5,"name":"WAL","firstName":"Emily","lastName":"Walker","active":true},{"id":6,"name":"WAL","firstName":"John","lastName":"Walker","active":true}]"""
        const val APP_DATA = """{"tenant":{"id":"4711","displayName":"Schule","name":"schule"},"user":{"id":1,"name":"max","roles":["STUDENT"],"person":{"id":77,"displayName":"Max Muster"},"students":[]},
            "currentSchoolYear":{"id":12,"name":"2026/2027","dateRange":{"start":"2026-08-01","end":"2027-07-31"},"timeGrid":{"schoolyearId":12,"units":[{"unitOfDay":1,"startTime":800,"endTime":845},{"unitOfDay":2,"startTime":850,"endTime":935}]}},
            "holidays":[{"id":1,"name":"Weihnachtsferien","start":"2026-12-23","end":"2027-01-06","bookable":false}]}"""
        const val RPC = """[{"id":5,"date":20270111,"startTime":800,"endTime":845,"kl":[{"id":3,"name":"9b","longname":"9b"}],"te":[{"id":8,"name":"VOG","longname":"Vogel","orgid":9,"orgname":"BER"}],
            "su":[{"id":1,"name":"M","longname":"Mathematik"}],"ro":[{"id":2,"name":"R1","longname":"Raum 1"}],"code":"irregular","substText":"Aufgaben"},
            {"id":6,"date":20270111,"startTime":850,"endTime":935,"kl":[],"te":[],"su":[{"id":1,"name":"D","longname":"Deutsch"}],"ro":[],"code":"cancelled"}]"""

        fun entry(id: Long, date: LocalDate, from: String, to: String, subject: String, teacher: String, room: String, status: String = "REGULAR", oldTeacher: String? = null, oldRoom: String? = null, text: String = "", type: String = "NORMAL_TEACHING_PERIOD"): JSONObject {
            fun res(type: String, name: String, status: String) = JSONObject().put("type", type).put("status", status).put("shortName", name).put("longName", "$name lang").put("displayName", name).put("displayNameLabel", JSONObject.NULL)
            fun pos(type: String, now: String, old: String?) = JSONArray(listOf(JSONObject()
                .put("current", if (now.isEmpty()) JSONObject.NULL else res(type, now, if (old == null) "REGULAR" else "ADDED"))
                .put("removed", old?.let { res(type, it, "REMOVED") } ?: JSONObject.NULL)))
            return JSONObject().put("ids", JSONArray(listOf(id))).put("duration", JSONObject().put("start", "${date}T$from").put("end", "${date}T$to"))
                .put("type", type).put("status", status).put("color", "#90caf9").put("notesAll", "").put("lessonText", "").put("lessonInfo", JSONObject.NULL)
                .put("substitutionText", text).put("texts", JSONArray())
                .put("position1", pos("SUBJECT", subject, null)).put("position2", pos("TEACHER", teacher, oldTeacher)).put("position3", pos("ROOM", room, oldRoom)).put("position4", JSONObject.NULL)
        }
    }
}
