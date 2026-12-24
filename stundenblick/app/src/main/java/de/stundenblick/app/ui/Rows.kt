package de.stundenblick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.stundenblick.app.notify.Texts
import java.time.LocalTime
import kotlin.math.roundToInt

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer)) { Column(Modifier.padding(vertical = 4.dp), content = content) }
}

@Composable
private fun Labels(title: String, note: String?, modifier: Modifier = Modifier) = Column(modifier) {
    Text(title)
    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun SwitchRow(title: String, value: Boolean, note: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Labels(title, note, Modifier.weight(1f).padding(end = 12.dp))
    Switch(value, null, enabled = enabled)
}

@Composable
fun ActionRow(title: String, note: String? = null, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp), Alignment.CenterStart,
) { Labels(title, note) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, value: T, note: String? = null, onChange: (T) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Labels(title, note)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> FilterChip(v == value, { onChange(v) }, { Text(label) }) }
    }
}

@Composable
fun SliderRow(title: String, value: Int, range: IntRange, step: Int, unit: String, onChange: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    fun rounded() = ((v / step).roundToInt() * step).coerceIn(range)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row { Text(title, Modifier.weight(1f)); Text("${rounded()} $unit", color = MaterialTheme.colorScheme.primary) }
        Slider(v, { v = it }, Modifier.semantics { contentDescription = title }, valueRange = range.first.toFloat()..range.last.toFloat(), onValueChangeFinished = { onChange(rounded()) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeRow(title: String, value: LocalTime, onChange: (LocalTime) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Text("${Texts.clock(value)} Uhr", color = MaterialTheme.colorScheme.primary)
    }
    if (open) {
        val state = rememberTimePickerState(value.hour, value.minute, true)
        AlertDialog(
            { open = false }, { TextButton({ onChange(LocalTime.of(state.hour, state.minute)); open = false }) { Text("OK") } },
            dismissButton = { TextButton({ open = false }) { Text("Abbrechen") } }, title = { Text(title) }, text = { TimePicker(state) },
        )
    }
}

/** Colour dots. [none] is the label of the extra choice for "no own colour" (null). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorRow(title: String, value: Int?, none: String?, onChange: (Int?) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(title, Modifier.padding(bottom = 4.dp))
    FlowRow(verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
        if (none != null) FilterChip(value == null, { onChange(null) }, { Text(none) }, Modifier.padding(end = 8.dp))
        Palette.choices.forEachIndexed { i, c ->
            Box(Modifier.size(44.dp).clickable { onChange(c) }.semantics { contentDescription = "Farbe ${i + 1}" }.padding(5.dp).background(Color(c), CircleShape).then(if (value == c) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier), Alignment.Center) {
                if (value == c) Icon(Icons.Default.Check, "Ausgewählt", tint = Color.White)
            }
        }
    }
}
