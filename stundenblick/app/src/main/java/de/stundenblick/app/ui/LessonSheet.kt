package de.stundenblick.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.stundenblick.app.App
import de.stundenblick.app.data.Settings
import de.stundenblick.app.data.SubjectPrefs
import de.stundenblick.app.model.Elem
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.notify.Texts
import java.time.LocalDateTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LessonSheet(app: App, l: Lesson, now: LocalDateTime, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(Texts.subject(l, app.settings), style = MaterialTheme.typography.headlineSmall)
                val kinds = l.kinds.filter { it != Kind.INFO }.sorted()
                if (kinds.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { kinds.forEach { KindLabel(it, isDark(app.settings), Modifier) } }
                Fact("Wann", "${Texts.day(l.date, now.toLocalDate())}, ${Texts.slotAndTime(l, app.repository.meta)}")
                Fact("Raum", names(l.rooms), names(l.oldRooms))
                Fact("Lehrkraft", names(l.teachers), names(l.oldTeachers))
                Fact("Klasse", names(l.classes))
                if (l.oldSubjects.isNotEmpty()) Fact("Fach", names(l.subjects), names(l.oldSubjects))
                Fact("Hinweis", l.info)
            }
            if (l.subjectKey.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("${l.subjectText(true)} anpassen", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium)
                Column(Modifier.padding(horizontal = 8.dp)) { SubjectEditor(app.settings, l.subjectKey) }
            }
        }
    }
}

private fun names(list: List<Elem>) = list.joinToString(", ") { if (it.long.isBlank() || it.long == it.short) it.short else "${it.long} (${it.short})" }

@Composable
private fun Fact(label: String, value: String, before: String = "") {
    if (value.isEmpty() && before.isEmpty()) return
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.width(92.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(value.ifEmpty { "Nicht eingetragen" })
            if (before.isNotEmpty()) Text("statt $before", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SubjectEditor(s: Settings, key: String) {
    val revision by s.revision.collectAsStateWithLifecycle()
    val p = remember(revision, key) { s.subjects()[key] ?: SubjectPrefs() }
    var name by remember(key) { mutableStateOf(p.name) }
    OutlinedTextField(
        name, { name = it; s.setSubject(key, p.copy(name = it.trim())) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        label = { Text("Eigener Name") }, singleLine = true,
    )
    ColorRow("Farbe", p.color, "Standard") { s.setSubject(key, p.copy(color = it)) }
    SwitchRow("Nicht benachrichtigen", p.muted) { s.setSubject(key, p.copy(muted = it)) }
    SwitchRow("Ausblenden", p.hidden, "Zum Beispiel für Kurse, die du nicht hast. Rückgängig in den Einstellungen unter „Fächer“.") { s.setSubject(key, p.copy(hidden = it)) }
}
