package de.stundenblick.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import de.stundenblick.app.model.Kind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.time.LocalTime
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class ThemeMode(val label: String) { SYSTEM("Wie System"), LIGHT("Hell"), DARK("Dunkel"), AMOLED("Schwarz") }
enum class ColorMode(val label: String) { AUTO("Pro Fach"), UNTIS("Aus Untis"), ACCENT("Einfarbig") }
enum class StartView(val label: String) { DAY("Tag"), WEEK("Woche") }
enum class ReminderMode(val label: String) { OFF("Aus"), FIRST("Nur erste Stunde"), ALL("Jede Stunde") }

/** The user's own wishes for one subject. */
data class SubjectPrefs(val name: String = "", val color: Int? = null, val hidden: Boolean = false, val muted: Boolean = false)

/** All settings. [revision] increases with every change so that the UI can redraw. */
class Settings(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision

    private inner class P<T>(val read: () -> T, val write: SharedPreferences.Editor.(T) -> Unit) : ReadWriteProperty<Any, T> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = read()
        override fun setValue(thisRef: Any, property: KProperty<*>, value: T) {
            sp.edit { write(value) }
            _revision.value++
        }
    }

    private fun bool(key: String, def: Boolean) = P({ sp.getBoolean(key, def) }, { putBoolean(key, it) })
    private fun int(key: String, def: Int) = P({ sp.getInt(key, def) }, { putInt(key, it) })
    private inline fun <reified E : Enum<E>> enum(key: String, def: E) =
        P({ enumValues<E>().firstOrNull { it.name == sp.getString(key, null) } ?: def }, { putString(key, it.name) })
    private fun time(key: String, def: String) =
        P<LocalTime>({ LocalTime.parse(sp.getString(key, def)) }, { putString(key, it.toString()) })

    // Appearance
    var theme by enum("theme", ThemeMode.SYSTEM)
    /** 0 follows the wallpaper colours on Android 12+. */
    var accent by int("accent", 0xff3f51b5.toInt())
    var colorMode by enum("colorMode", ColorMode.AUTO)
    var startView by enum("startView", StartView.DAY)
    var longSubject by bool("longSubject", true)
    var longTeacher by bool("longTeacher", false)
    var showTeacher by bool("showTeacher", true)
    var showRoom by bool("showRoom", true)
    var showClass by bool("showClass", false)
    var showInfo by bool("showInfo", true)
    var showCancelled by bool("showCancelled", true)
    var showBreaks by bool("showBreaks", true)
    var showWeekend by bool("showWeekend", false)
    var mergeDoubles by bool("mergeDoubles", true)
    var compact by bool("compact", false)

    // Updates
    var syncMinutes by int("syncMinutes", 15)
    var wifiOnly by bool("wifiOnly", false)
    var nightPause by bool("nightPause", true)

    // Notifications
    var notify by bool("notify", true)
    var daysAhead by int("daysAhead", 7)
    var showBackToNormal by bool("notifyNormal", true)
    var quiet by bool("quiet", true)
    var quietFrom by time("quietFrom", "22:00")
    var quietTo by time("quietTo", "06:00")
    var reminder by enum("reminder", ReminderMode.OFF)
    var reminderMinutes by int("reminderMinutes", 10)
    var summary by bool("summary", false)
    var summaryTime by time("summaryTime", "19:00")
    var ongoing by bool("ongoing", false)

    fun notifies(k: Kind) = sp.getBoolean("notify_${k.name}", k != Kind.EVENT)
    fun setNotifies(k: Kind, on: Boolean) {
        sp.edit { putBoolean("notify_${k.name}", on) }
        _revision.value++
    }

    fun isQuiet(t: LocalTime) = quiet && inRange(t, quietFrom, quietTo)

    // Subjects
    fun subjects(): Map<String, SubjectPrefs> {
        val o = JSONObject(sp.getString("subjects", "{}")!!)
        return o.keys().asSequence().associateWith { k ->
            o.getJSONObject(k).let { SubjectPrefs(it.optString("n"), if (it.has("c")) it.getInt("c") else null, it.optBoolean("h"), it.optBoolean("m")) }
        }
    }

    fun setSubject(key: String, p: SubjectPrefs) {
        val o = JSONObject(sp.getString("subjects", "{}")!!)
        if (p == SubjectPrefs()) o.remove(key)
        else o.put(key, JSONObject().put("n", p.name).put("h", p.hidden).put("m", p.muted).apply { p.color?.let { put("c", it) } })
        sp.edit { putString("subjects", o.toString()) }
        _revision.value++
    }

    /** Every subject gets the next free number once and keeps it, so that colours never change or clash early. */
    var colorNumbers: Map<String, Int> = JSONObject(sp.getString("colorNumbers", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getInt(it) } }
        private set

    fun numberSubjects(keys: Collection<String>) {
        val new = keys.toSortedSet() - colorNumbers.keys - ""
        if (new.isEmpty()) return
        colorNumbers = colorNumbers + new.mapIndexed { i, k -> k to colorNumbers.size + i }
        sp.edit { putString("colorNumbers", JSONObject(colorNumbers).toString()) }
    }

    fun forgetColors() {
        colorNumbers = emptyMap()
        sp.edit { remove("colorNumbers") }
    }

    companion object {
        /** True inside [from]..[to), also when the range crosses midnight. */
        fun inRange(t: LocalTime, from: LocalTime, to: LocalTime) = if (from <= to) t >= from && t < to else t >= from || t < to
    }
}
