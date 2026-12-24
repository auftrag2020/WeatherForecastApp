package de.stundenblick.app.net

import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Meta
import de.stundenblick.app.model.Target
import de.stundenblick.app.net.UntisParser.str
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64

/** The user has to act (wrong password, revoked key). Never retried automatically: WebUntis locks accounts. */
class LoginException(message: String) : IOException(message)

/** WebUntis answered, but not with what was asked for. */
class ServerException(message: String, val status: Int = 0) : IOException(message)

data class School(val name: String, val address: String, val loginName: String, val server: String)

/** Either [password] or [key] (from the Untis Mobile QR code) is set. */
data class Credentials(val server: String, val school: String, val user: String, val password: String = "", val key: String = "") {
    fun toJson(): JSONObject = JSONObject().put("server", server).put("school", school).put("user", user).put("password", password).put("key", key)

    companion object {
        fun fromJson(o: JSONObject) = Credentials(o.getString("server"), o.getString("school"), o.getString("user"), o.getString("password"), o.getString("key"))

        /** Reads "untis://setschool?url=…&school=…&user=…&key=…", the content of the WebUntis QR code. */
        fun fromQr(text: String): Credentials? {
            val t = text.trim()
            if (!t.startsWith("untis://setschool", ignoreCase = true)) return null
            // A "+" is a literal plus here (it occurs in user names), so it must not become a space.
            val q = t.substringAfter('?', "").split('&').associate {
                it.substringBefore('=').lowercase() to java.net.URLDecoder.decode(it.substringAfter('=', "").replace("+", "%2B"), "UTF-8")
            }
            val c = Credentials(cleanServer(q["url"].orEmpty()), q["school"].orEmpty(), q["user"].orEmpty(), key = q["key"].orEmpty())
            return c.takeIf { it.server.isNotEmpty() && it.school.isNotEmpty() && it.user.isNotEmpty() && it.key.isNotEmpty() }
        }

        /** Host name only; the connection itself is always HTTPS. */
        fun cleanServer(s: String) = s.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore('?')
            .takeIf { it.matches(Regex("[A-Za-z0-9.-]+(:\\d+)?")) }.orEmpty()
    }
}

/** Cookies and token of a login. Kept between syncs so that the app logs in as rarely as possible. */
data class Session(val cookies: Map<String, String> = emptyMap(), val token: String = "", val personId: Long = 0, val personType: Int = 0) {
    fun toJson(): JSONObject = JSONObject().put("c", JSONObject(cookies)).put("t", token).put("p", personId).put("pt", personType)

    companion object {
        fun fromJson(o: JSONObject) = Session(
            o.getJSONObject("c").let { c -> c.keys().asSequence().associateWith { c.getString(it) } },
            o.getString("t"), o.optLong("p"), o.optInt("pt"),
        )
    }
}

/** Which interface delivers this account's timetable. */
enum class Source { MY_TIMETABLE, STANDARD, RPC }

class UntisClient(
    private val cred: Credentials,
    session: Session = Session(),
    private val baseUrl: String = "https://${cred.server}/WebUntis",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val cookies = session.cookies.toMutableMap()
    private var token = session.token
    private var personId = session.personId
    private var personType = session.personType

    val session get() = Session(cookies.toMap(), token, personId, personType)

    // ---- Login ----

    private fun login() {
        cookies.clear()
        token = ""
        cookies["schoolname"] = "\"_" + Base64.getEncoder().encodeToString(cred.school.toByteArray()) + "\""
        if (cred.key.isNotEmpty()) loginWithKey() else loginWithPassword()
        fetchToken()
    }

    private fun loginWithPassword() {
        val params = JSONObject().put("user", cred.user).put("password", cred.password).put("client", CLIENT)
        val r = rpc("jsonrpc.do?school=${enc(cred.school)}", "authenticate", params) as? JSONObject
            ?: throw ServerException("Unerwartete Antwort beim Anmelden")
        if (r.str("sessionId").isNotEmpty()) cookies["JSESSIONID"] = r.str("sessionId")
        personId = r.optLong("personId")
        personType = r.optInt("personType")
    }

    private fun loginWithKey() {
        try {
            otp(clock())
        } catch (e: LoginException) {
            // The code may have expired on the way at a 30-second boundary; the next one decides.
            otp(clock() + 30_000)
        }
        if ("JSESSIONID" !in cookies) throw LoginException("WebUntis hat keine Sitzung geöffnet. Bitte den QR-Code neu scannen.")
    }

    private fun otp(codeTime: Long) {
        userData(cred.key, codeTime)
    }

    private fun userData(key: String, codeTime: Long): JSONObject? {
        val code = try {
            Totp.code(key, codeTime)
        } catch (e: IllegalArgumentException) {
            throw LoginException("Der Schlüssel aus dem QR-Code ist ungültig.")
        }
        val auth = JSONObject().put("clientTime", clock()).put("user", cred.user).put("otp", code)
        return rpc("jsonrpc_intern.do?m=getUserData2017&school=${enc(cred.school)}&v=i2.2", "getUserData2017", JSONArray().put(JSONObject().put("auth", auth))) as? JSONObject
    }

    private fun fetchToken() {
        val r = http("GET", "$baseUrl/api/token/new")
        if (r.code != 200 || r.body.isBlank() || r.body.trimStart().startsWith("<")) {
            throw if (r.code >= 500) ServerException("WebUntis ist gerade nicht erreichbar (${r.code})", r.code)
            else SessionExpired()
        }
        token = r.body.trim().trim('"')
    }

    private class SessionExpired : IOException("Sitzung abgelaufen")

    /** Runs [block] and logs in first, or again, when the session is missing or has expired. */
    private fun <T> authed(block: () -> T): T {
        var fresh = false
        if (cookies["JSESSIONID"].isNullOrEmpty()) {
            loginChecked(); fresh = true
        }
        return try {
            block()
        } catch (e: SessionExpired) {
            if (fresh) throw ServerException("WebUntis lehnt die Sitzung ab. Ist die Zwei-Faktor-Anmeldung aktiv, bitte den QR-Code verwenden.")
            loginChecked()
            try {
                block()
            } catch (e: SessionExpired) {
                throw ServerException("WebUntis lehnt die Sitzung ab. Bitte neu anmelden.")
            }
        }
    }

    private fun loginChecked() = try {
        login()
    } catch (e: SessionExpired) {
        throw ServerException("WebUntis hat keinen Zugang ausgestellt. Ist die Zwei-Faktor-Anmeldung aktiv, bitte den QR-Code verwenden.")
    }

    // ---- Data ----

    fun meta(): Meta = authed {
        val app = rest("v1/app/data", null)
        val menu = optional { rest("v1/timetable/menu", null) }
        val grid = optional { rest("v1/timetable/grid?timetableType=MY_TIMETABLE", null) }
        val m = UntisParser.meta(app, menu, grid)
        if (m.targets.isEmpty() && personId > 0) {
            m.copy(targets = listOf(Target(if (personType == 2) "TEACHER" else "STUDENT", personId, "Mein Stundenplan", true)))
        } else m
    }

    fun classes(meta: Meta, day: LocalDate): List<Target> = authed {
        UntisParser.classes(rest("v1/timetable/filter?resourceType=CLASS&timetableType=STANDARD&start=$day&end=${day.plusDays(6)}", meta))
    }

    /**
     * Full names of the teachers by their short name. The timetable itself only has surnames. Empty when the
     * school does not share them. Call it only after a successful request, so that the login is known to be right.
     */
    fun teachers(): Map<String, String> {
        // The mobile interface opens a session of its own, which must not replace the one in use.
        val before = cookies.toMap()
        val mobile = refusable {
            val key = cred.key.ifEmpty {
                val params = JSONObject().put("userName", cred.user).put("password", cred.password)
                rpc("jsonrpc_intern.do?m=getAppSharedSecret&school=${enc(cred.school)}&v=i2.2", "getAppSharedSecret", JSONArray().put(params)) as? String
            }
            key?.let { UntisParser.teachers(userData(it, clock())?.optJSONObject("masterData")?.optJSONArray("teachers")) }
        }
        cookies.clear()
        cookies.putAll(before)
        if (!mobile.isNullOrEmpty()) return mobile
        return refusable { UntisParser.teachers(rpc("jsonrpc.do?school=${enc(cred.school)}", "getTeachers", JSONObject()) as? JSONArray) }.orEmpty()
    }

    private fun <T> refusable(block: () -> T): T? = try {
        block()
    } catch (e: LoginException) {
        null
    } catch (e: ServerException) {
        null
    } catch (e: SessionExpired) {
        null
    }

    /**
     * Fetches lessons and reports which [Source] delivered them. With [known] only that one is asked, so
     * a passing server problem never silently switches the source. That would look like timetable changes.
     */
    fun lessons(target: Target, meta: Meta, from: LocalDate, to: LocalDate, known: Source? = null): Pair<List<Lesson>, Source> = authed {
        val sources = known?.let { listOf(it) }
            ?: if (target.own) Source.entries else listOf(Source.STANDARD, Source.RPC)
        var error: IOException? = null
        for (s in sources) {
            try {
                val list = if (s == Source.RPC) rpcLessons(target, from, to) else restLessons(target, meta, from, to, s)
                if (list != null) return@authed list to s
                error = error ?: ServerException("Deine Schule gibt diesen Stundenplan nicht frei.", 403)
            } catch (e: ServerException) {
                if (e.status == 429 || e.status >= 500) throw e
                error = error ?: e
            } catch (e: JSONException) {
                error = error ?: ServerException("WebUntis hat in einem unbekannten Format geantwortet.")
            }
        }
        throw error!!
    }

    private fun restLessons(t: Target, meta: Meta, from: LocalDate, to: LocalDate, s: Source): List<Lesson>? = UntisParser.entries(
        rest(
            "v1/timetable/entries?start=$from&end=$to&format=${meta.formats[t.type] ?: 1}&resourceType=${t.type}" +
                "&resources=${t.id}&periodTypes=&timetableType=${s.name}&layout=START_TIME", meta,
        ),
    )

    private fun rpcLessons(t: Target, from: LocalDate, to: LocalDate): List<Lesson> {
        val fields = JSONArray(listOf("id", "name", "longname"))
        val options = JSONObject()
            .put("element", JSONObject().put("id", t.id).put("type", when (t.type) { "CLASS" -> 1; "TEACHER" -> 2; else -> 5 }))
            .put("startDate", from.format(DateTimeFormatter.BASIC_ISO_DATE).toInt()).put("endDate", to.format(DateTimeFormatter.BASIC_ISO_DATE).toInt())
            .put("showInfo", true).put("showSubstText", true).put("showLsText", true)
            .put("klasseFields", fields).put("roomFields", fields).put("subjectFields", fields).put("teacherFields", fields)
        val r = rpc("jsonrpc.do?school=${enc(cred.school)}", "getTimetable", JSONObject().put("options", options))
        return UntisParser.rpcTimetable(r as? JSONArray ?: throw ServerException("WebUntis hat keinen Stundenplan geliefert."))
    }

    private fun optional(block: () -> JSONObject): JSONObject? = try {
        block()
    } catch (e: ServerException) {
        null
    } catch (e: JSONException) {
        null
    }

    // ---- Transport ----

    private fun rest(path: String, meta: Meta?): JSONObject {
        if (token.isEmpty()) fetchToken()
        var r = restRaw(path, meta)
        if (r.code == 401) {
            fetchToken()
            r = restRaw(path, meta)
        }
        if (r.code == 401 || r.code in 300..399) throw SessionExpired()
        if (r.code != 200) throw httpError(r.code)
        return JSONObject(r.body)
    }

    private fun restRaw(path: String, meta: Meta?) = http(
        "GET", "$baseUrl/api/rest/view/$path",
        headers = buildMap {
            put("Authorization", "Bearer $token")
            if (meta != null && meta.tenantId.isNotEmpty()) put("Tenant-Id", meta.tenantId)
            if (meta != null && meta.schoolYearId > 0) put("X-Webuntis-Api-School-Year-Id", meta.schoolYearId.toString())
        },
    )

    private fun rpc(path: String, method: String, params: Any): Any? {
        val r = http("POST", "$baseUrl/$path", JSONObject().put("id", clock().toString()).put("method", method).put("params", params).put("jsonrpc", "2.0").toString())
        if (r.code != 200) throw httpError(r.code)
        val o = try {
            JSONObject(r.body)
        } catch (e: JSONException) {
            throw ServerException("WebUntis hat unerwartet geantwortet. Stimmt die Schule?")
        }
        o.optJSONObject("error")?.let { throw rpcError(it, method) }
        return o.opt("result")
    }

    private fun rpcError(e: JSONObject, method: String): IOException = when (val code = e.optInt("code")) {
        -8504, -8502, -8521 -> LoginException(if (cred.key.isNotEmpty()) "Der QR-Code gilt nicht mehr. Bitte in WebUntis neu anzeigen und scannen." else "Benutzername oder Passwort ist falsch.")
        -8522 -> LoginException("Dieses Konto ist in WebUntis gesperrt.")
        -8500 -> LoginException("Diese Schule gibt es auf dem Server nicht.")
        -8520 -> SessionExpired()
        -8509 -> ServerException("Deine Schule gibt diesen Stundenplan nicht frei.", 403)
        -8524 -> ServerException("Die Uhr des Handys geht falsch. Bitte automatische Uhrzeit einschalten.")
        else -> if (method == "authenticate" || method == "getUserData2017") LoginException("Anmeldung abgelehnt: ${e.str("message").ifEmpty { "Fehler $code" }}")
        else ServerException("WebUntis meldet: ${e.str("message").ifEmpty { "Fehler $code" }}")
    }

    private fun httpError(code: Int) = ServerException(
        when {
            code == 403 -> "Deine Schule gibt diesen Stundenplan nicht frei."
            code == 429 -> "Zu viele Anfragen. WebUntis bittet um eine Pause."
            code >= 500 -> "WebUntis ist gerade nicht erreichbar ($code)."
            else -> "WebUntis antwortet mit Fehler $code."
        }, code,
    )

    private class Response(val code: Int, val body: String)

    private fun http(method: String, url: String, body: String? = null, headers: Map<String, String> = emptyMap()): Response {
        val c = open(method, url, body, headers + ("Cookie" to cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }))
        try {
            val code = c.responseCode
            c.headerFields.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }.flatMap { it.value }.forEach {
                val pair = it.substringBefore(';')
                val value = pair.substringAfter('=', "")
                if (value.isNotEmpty()) cookies[pair.substringBefore('=').trim()] = value
            }
            return Response(code, read(c, code))
        } finally {
            c.disconnect()
        }
    }

    companion object {
        private const val CLIENT = "StundenBlick"
        private const val SEARCH_URL = "https://schoolsearch.webuntis.com/schoolquery2"

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        private fun open(method: String, url: String, body: String?, headers: Map<String, String>): HttpURLConnection =
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("User-Agent", "$CLIENT/1.0 (Android)")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    outputStream.use { it.write(body.toByteArray()) }
                }
            }

        private fun read(c: HttpURLConnection, code: Int) =
            (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()

        fun searchSchools(query: String, url: String = SEARCH_URL): List<School> {
            val req = JSONObject().put("id", "1").put("method", "searchSchool").put("jsonrpc", "2.0")
                .put("params", JSONArray().put(JSONObject().put("search", query.trim())))
            val c = open("POST", url, req.toString(), emptyMap())
            try {
                val code = c.responseCode
                if (code != 200) throw ServerException("Die Schulsuche ist gerade nicht erreichbar ($code).", code)
                return parseSchools(JSONObject(read(c, code)))
            } catch (e: JSONException) {
                throw ServerException("Die Schulsuche hat unerwartet geantwortet.")
            } finally {
                c.disconnect()
            }
        }

        fun parseSchools(o: JSONObject): List<School> {
            o.optJSONObject("error")?.let {
                if (it.optInt("code") == -6003) throw ServerException("Zu viele Treffer. Bitte genauer suchen, am besten mit dem Ort.")
                throw ServerException("Die Schulsuche meldet: ${it.str("message")}")
            }
            return UntisParser.objects(o.getJSONObject("result").optJSONArray("schools")).map {
                School(it.str("displayName"), it.str("address"), it.str("loginName"), Credentials.cleanServer(it.str("server").ifEmpty { it.str("serverUrl") }))
            }.filter { it.server.isNotEmpty() && it.loginName.isNotEmpty() }
        }
    }
}
