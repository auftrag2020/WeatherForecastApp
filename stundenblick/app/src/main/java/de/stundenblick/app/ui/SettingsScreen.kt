package de.stundenblick.app.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.stundenblick.app.App
import de.stundenblick.app.data.ColorMode
import de.stundenblick.app.data.ReminderMode
import de.stundenblick.app.data.StartView
import de.stundenblick.app.data.ThemeMode
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Target
import de.stundenblick.app.notify.Notifier
import de.stundenblick.app.widget.DayWidget
import de.stundenblick.app.widget.NowWidget
import de.stundenblick.app.work.Scheduler
import de.stundenblick.app.work.Sync
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
fun SettingsScreen(app: App, revision: Int) {
    val s = app.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var targets by remember { mutableStateOf<List<Target>?>(null) }
    var loadingTargets by remember { mutableStateOf(false) }
    var editSubject by remember { mutableStateOf<String?>(null) }
    var askLogout by remember { mutableStateOf(false) }

    fun open(intent: Intent) = runCatching { context.startActivity(intent) }
    /** Settings that change when something is downloaded or shown. */
    fun reschedule() {
        Scheduler.start(app)
        Sync.refreshSurfaces(app)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Einstellungen", style = MaterialTheme.typography.headlineMedium)

        Section("Benachrichtigungen") {
            if (!Notifier.allowed(app)) ActionRow("Benachrichtigungen sind blockiert", "Tippe hier, um sie in Android zu erlauben.") {
                open(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
            }
            SwitchRow("Bei Änderungen benachrichtigen", s.notify) { s.notify = it }
            if (s.notify) {
                Kind.entries.forEach { k ->
                    val note = when (k) {
                        Kind.OTHER -> "Verschobene Stunden und alles, was Untis sonst als geändert markiert"
                        Kind.INFO -> "Neuer Text zu einer Stunde"
                        else -> null
                    }
                    SwitchRow(k.label, s.notifies(k), note) { s.setNotifies(k, it) }
                }
                SwitchRow("Zurückgenommene Änderungen", s.showBackToNormal, "Zum Beispiel: Mathe findet doch statt") { s.showBackToNormal = it }
                SliderRow("So weit im Voraus", s.daysAhead, 1..14, 1, if (s.daysAhead == 1) "Tag" else "Tage") { s.daysAhead = it }
                SwitchRow("Ruhezeit", s.quiet, "Benachrichtigungen kommen dann lautlos") { s.quiet = it }
                if (s.quiet) {
                    TimeRow("Ruhe ab", s.quietFrom) { s.quietFrom = it }
                    TimeRow("Ruhe bis", s.quietTo) { s.quietTo = it }
                }
            }
            ActionRow("Ton und Vibration", "Für jede Art einzeln in Android einstellen") {
                open(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
            }
            ActionRow("Test-Benachrichtigung senden") { Notifier.showTest(app, app.repository, clock()) }
        }

        Section("Erinnerungen") {
            ChoiceRow("Vor der Stunde erinnern", ReminderMode.entries.map { it to it.label }, s.reminder) { s.reminder = it; reschedule() }
            if (s.reminder != ReminderMode.OFF) SliderRow("Vorlauf", s.reminderMinutes, 5..90, 5, "Min.") { s.reminderMinutes = it; reschedule() }
            SwitchRow("Tagesübersicht", s.summary, "Morgens für heute, ab 12 Uhr für morgen") { s.summary = it; reschedule() }
            if (s.summary) TimeRow("Uhrzeit", s.summaryTime) { s.summaryTime = it; reschedule() }
            SwitchRow("Aktuelle Stunde dauerhaft anzeigen", s.ongoing, "Lautlos in der Benachrichtigungsleiste, mit Countdown") { s.ongoing = it; reschedule() }
        }

        Section("Widgets") {
            fun pin(type: Class<*>) {
                val m = AppWidgetManager.getInstance(context)
                if (m.isRequestPinAppWidgetSupported) m.requestPinAppWidget(ComponentName(context, type), null, null)
            }
            ActionRow("Tagesplan hinzufügen", "Alle Stunden des Tages mit Änderungen") { pin(DayWidget::class.java) }
            ActionRow("„Jetzt und danach“ hinzufügen", "Aktuelle Stunde mit Countdown") { pin(NowWidget::class.java) }
            Text(
                "Aussehen ändern: Widget auf dem Startbildschirm lange drücken und das Stift- oder Zahnrad-Symbol antippen.",
                Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Section("Aussehen") {
            ChoiceRow("Design", ThemeMode.entries.map { it to it.label }, s.theme) { s.theme = it }
            ColorRow("Akzentfarbe", s.accent.takeIf { it != 0 }, if (Build.VERSION.SDK_INT >= 31) "Vom Hintergrundbild" else null) { s.accent = it ?: 0 }
            ChoiceRow("Farben der Fächer", ColorMode.entries.map { it to it.label }, s.colorMode) { s.colorMode = it }
            ChoiceRow("Beim Öffnen zeigen", StartView.entries.map { it to it.label }, s.startView) { s.startView = it }
            SwitchRow("Kompakte Darstellung", s.compact) { s.compact = it }
        }

        Section("Stundenplan") {
            SwitchRow("Lange Fachnamen", s.longSubject, "Mathematik statt M") { s.longSubject = it }
            SwitchRow("Lehrkraft anzeigen", s.showTeacher) { s.showTeacher = it }
            if (s.showTeacher) SwitchRow("Ganzer Name der Lehrkraft", s.longTeacher, "Mit Vornamen, wenn deine Schule ihn in Untis freigibt. Die Wochenansicht zeigt immer das Kürzel.") { s.longTeacher = it }
            SwitchRow("Raum anzeigen", s.showRoom) { s.showRoom = it }
            SwitchRow("Klasse anzeigen", s.showClass) { s.showClass = it }
            SwitchRow("Hinweistexte anzeigen", s.showInfo) { s.showInfo = it }
            SwitchRow("Entfallene Stunden anzeigen", s.showCancelled) { s.showCancelled = it }
            SwitchRow("Doppelstunden zusammenfassen", s.mergeDoubles) { s.mergeDoubles = it }
            SwitchRow("Pausen anzeigen", s.showBreaks) { s.showBreaks = it }
            SwitchRow("Wochenende anzeigen", s.showWeekend) { s.showWeekend = it }
        }

        val prefs = remember(revision) { s.subjects() }
        val lessons by app.repository.weeks.collectAsStateWithLifecycle()
        val subjects = remember(lessons, revision) {
            (lessons.values.flatten().filter { it.subjectKey.isNotEmpty() }.associate { it.subjectKey to it.subjectText(true) } + prefs.keys.filter { k -> lessons.values.flatten().none { it.subjectKey == k } }.associateWith { it }).toSortedMap()
        }
        if (subjects.isNotEmpty()) Section("Fächer") {
            subjects.forEach { (key, name) ->
                val p = prefs[key]
                val note = listOfNotNull(p?.name?.ifEmpty { null }?.let { "Eigener Name: $it" }, "ausgeblendet".takeIf { p?.hidden == true }, "ohne Benachrichtigung".takeIf { p?.muted == true }).joinToString(", ")
                ActionRow(name, note.ifEmpty { null }) { editSubject = key }
            }
        }

        Section("Aktualisierung") {
            ChoiceRow(
                "Neue Daten abrufen", listOf(5 to "5 Min.", 10 to "10 Min.", 15 to "15 Min.", 30 to "30 Min.", 60 to "1 Std."), s.syncMinutes,
                "Kürzer ist aktueller, braucht aber mehr Akku. Android verschiebt Abrufe manchmal, wenn das Handy lange liegt.",
            ) { s.syncMinutes = it; reschedule() }
            SwitchRow("Nachts pausieren", s.nightPause, "Von 23 bis 5 Uhr") { s.nightPause = it; reschedule() }
            SwitchRow("Nur im WLAN", s.wifiOnly) { s.wifiOnly = it; reschedule() }
            ActionRow("Akku-Optimierung", "Kommen Benachrichtigungen zu spät? Stelle StundenBlick hier auf „Nicht optimiert“.") {
                open(Intent(SystemSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        Section("Konto") {
            ActionRow("Angezeigter Stundenplan", app.repository.target?.name) {
                if (!loadingTargets) scope.launch {
                    loadingTargets = true
                    targets = try {
                        app.repository.availableTargets()
                    } catch (e: IOException) {
                        app.repository.meta.targets
                    }
                    loadingTargets = false
                }
            }
            if (loadingTargets) CircularProgressIndicator(Modifier.padding(16.dp))
            ActionRow("Abmelden", app.repository.accountName) { askLogout = true }
        }
        Text("StundenBlick 1.0.1, inoffizielle App, nicht von der Untis GmbH", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    targets?.let { list ->
        AlertDialog({ targets = null }, { TextButton({ targets = null }) { Text("Schließen") } }, title = { Text("Stundenplan wählen") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                list.forEach { t ->
                    ActionRow(t.name, if (t.own) "Eigener Stundenplan" else "Klasse") {
                        targets = null
                        scope.launch { app.repository.selectTarget(t); Sync.run(app) }
                    }
                }
            }
        })
    }
    editSubject?.let { key ->
        AlertDialog({ editSubject = null }, { TextButton({ editSubject = null }) { Text("Fertig") } }, title = { Text(subjectTitle(app, key)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { SubjectEditor(s, key) }
        })
    }
    if (askLogout) AlertDialog(
        { askLogout = false },
        {
            TextButton({
                askLogout = false
                scope.launch {
                    Scheduler.stop(app)
                    Notifier.cancelAll(app)
                    app.repository.logout()
                    Sync.refreshSurfaces(app)
                }
            }) { Text("Abmelden") }
        },
        dismissButton = { TextButton({ askLogout = false }) { Text("Abbrechen") } },
        title = { Text("Abmelden?") }, text = { Text("Anmeldedaten und Stundenplan werden von diesem Handy gelöscht. Deine Einstellungen bleiben.") },
    )
}

private fun subjectTitle(app: App, key: String) =
    app.repository.weeks.value.values.flatten().firstOrNull { it.subjectKey == key }?.subjectText(true) ?: key
