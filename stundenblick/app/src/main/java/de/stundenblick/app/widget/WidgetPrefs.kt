package de.stundenblick.app.widget

import android.content.Context
import android.content.res.Configuration
import androidx.core.content.edit
import de.stundenblick.app.data.Settings
import de.stundenblick.app.data.ThemeMode
import org.json.JSONObject

enum class WidgetTheme(val label: String) { APP("Wie App"), LIGHT("Hell"), DARK("Dunkel") }
enum class WidgetDay(val label: String) { AUTO("Automatisch"), TODAY("Heute"), TOMORROW("Morgen") }

/** Look of one widget on the home screen. */
data class WidgetPrefs(
    val theme: WidgetTheme = WidgetTheme.APP,
    val opacity: Int = 100,
    val textPercent: Int = 100,
    val day: WidgetDay = WidgetDay.AUTO,
    val header: Boolean = true,
    val time: Boolean = true,
    val room: Boolean = true,
    val teacher: Boolean = true,
    val longNames: Boolean = true,
    val cancelled: Boolean = true,
    val hidePast: Boolean = false,
    val tint: Boolean = false,
) {
    fun dark(context: Context, s: Settings) = when (theme) {
        WidgetTheme.LIGHT -> false
        WidgetTheme.DARK -> true
        WidgetTheme.APP -> when (s.theme) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK, ThemeMode.AMOLED -> true
            ThemeMode.SYSTEM -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
    }

    fun save(context: Context, id: Int) = prefs(context).edit {
        putString(
            id.toString(),
            JSONObject().put("theme", theme.name).put("opacity", opacity).put("text", textPercent).put("day", day.name)
                .put("header", header).put("time", time).put("room", room).put("teacher", teacher).put("long", longNames)
                .put("cancelled", cancelled).put("hidePast", hidePast).put("tint", tint).toString(),
        )
    }

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

        fun load(context: Context, id: Int): WidgetPrefs {
            val o = JSONObject(prefs(context).getString(id.toString(), null) ?: return WidgetPrefs())
            return WidgetPrefs(
                WidgetTheme.valueOf(o.getString("theme")), o.getInt("opacity"), o.getInt("text"), WidgetDay.valueOf(o.getString("day")),
                o.getBoolean("header"), o.getBoolean("time"), o.getBoolean("room"), o.getBoolean("teacher"), o.getBoolean("long"),
                o.getBoolean("cancelled"), o.getBoolean("hidePast"), o.getBoolean("tint"),
            )
        }

        fun delete(context: Context, ids: IntArray) = prefs(context).edit { ids.forEach { remove(it.toString()) } }
    }
}
