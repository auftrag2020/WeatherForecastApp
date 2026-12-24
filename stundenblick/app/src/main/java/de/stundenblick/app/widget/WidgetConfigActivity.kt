package de.stundenblick.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.stundenblick.app.App
import de.stundenblick.app.ui.AppTheme
import de.stundenblick.app.ui.ChoiceRow
import de.stundenblick.app.ui.Section
import de.stundenblick.app.ui.SliderRow
import de.stundenblick.app.ui.SwitchRow

/** Opens when a widget is added and when the user edits it on the home screen. */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        // Leaving with "back" keeps the widget, with the standard look or the last choices.
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        val list = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className != NowWidget::class.java.name
        val app = App.of(this)
        setContent {
            AppTheme(app.settings) {
                Surface(Modifier.fillMaxSize()) {
                    WidgetConfig(WidgetPrefs.load(this, id), list, { it.save(this, id); Widgets.updateAll(this) }, ::finish)
                }
            }
        }
    }
}

@Composable
fun WidgetConfig(initial: WidgetPrefs, list: Boolean, onChange: (WidgetPrefs) -> Unit, onDone: () -> Unit) {
    var p by remember { mutableStateOf(initial) }
    fun set(n: WidgetPrefs) {
        p = n
        onChange(n)
    }
    Column(Modifier.safeDrawingPadding().padding(16.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text("Widget anpassen", style = MaterialTheme.typography.headlineMedium)
            Section("Aussehen") {
                ChoiceRow("Design", WidgetTheme.entries.map { it to it.label }, p.theme) { set(p.copy(theme = it)) }
                SliderRow("Deckkraft des Hintergrunds", p.opacity, 0..100, 5, "%") { set(p.copy(opacity = it)) }
                SliderRow("Textgröße", p.textPercent, 70..150, 10, "%") { set(p.copy(textPercent = it)) }
                SwitchRow("Hintergrund in Akzentfarbe tönen", p.tint) { set(p.copy(tint = it)) }
            }
            Section("Inhalt") {
                if (list) {
                    ChoiceRow("Tag", WidgetDay.entries.map { it to it.label }, p.day, "Automatisch wechselt nach der letzten Stunde zum nächsten Schultag.") { set(p.copy(day = it)) }
                    SwitchRow("Kopfzeile mit Datum und Aktualisieren", p.header) { set(p.copy(header = it)) }
                    SwitchRow("Vergangene Stunden ausblenden", p.hidePast) { set(p.copy(hidePast = it)) }
                }
                SwitchRow("Uhrzeiten", p.time) { set(p.copy(time = it)) }
                SwitchRow("Räume", p.room) { set(p.copy(room = it)) }
                SwitchRow("Lehrkräfte", p.teacher) { set(p.copy(teacher = it)) }
                SwitchRow("Lange Fachnamen", p.longNames) { set(p.copy(longNames = it)) }
                SwitchRow("Entfallene Stunden", p.cancelled) { set(p.copy(cancelled = it)) }
            }
        }
        Button(onDone, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Fertig") }
    }
}
