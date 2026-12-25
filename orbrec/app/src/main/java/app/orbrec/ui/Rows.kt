package app.orbrec.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(top = 20.dp)) {
        Text(
            title, Modifier.padding(horizontal = 4.dp, vertical = 8.dp).semantics { heading() },
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
        )
        Group(content)
    }
}

@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 6.dp), content = content)
    }
}

@Composable
private fun Labels(title: String, hint: String?, modifier: Modifier = Modifier) = Column(modifier) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    if (hint != null) Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun Modifier.row() = fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)

@Composable
fun Toggle(title: String, on: Boolean, hint: String? = null, change: (Boolean) -> Unit) {
    Row(Modifier.toggleable(on, role = Role.Switch, onValueChange = change).row(), verticalAlignment = Alignment.CenterVertically) {
        Labels(title, hint, Modifier.weight(1f).padding(end = 16.dp))
        Switch(on, null)
    }
}

@Composable
fun MaxToggle(on: Boolean, change: (Boolean) -> Unit) =
    Toggle("Max for this phone", on, "Full screen resolution, the screen's top frame rate, best picture and sound. Makes large files.", change)

@Composable
fun Tap(title: String, hint: String? = null, action: () -> Unit) {
    Row(Modifier.clickable(onClick = action).row(), verticalAlignment = Alignment.CenterVertically) { Labels(title, hint) }
}

@Composable
fun <T> Choice(title: String, value: T, options: List<T>, label: (T) -> String, hint: (T) -> String? = { null }, change: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Tap(title, label(value)) { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { TextButton({ open = false }) { Text("Close") } },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { o ->
                    Row(
                        Modifier.fillMaxWidth().selectable(o == value, role = Role.RadioButton) { open = false; change(o) }.heightIn(min = 48.dp).padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(o == value, null)
                        Labels(label(o), hint(o), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
    )
}

@Composable
fun Slide(title: String, value: Int, range: IntRange, step: Int, label: (Int) -> String, change: (Int) -> Unit) {
    var at by remember(value) { mutableFloatStateOf(value.toFloat()) }
    fun rounded() = (at / step).roundToInt() * step
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(label(rounded()), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            at, { at = it }, valueRange = range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished = { change(rounded().coerceIn(range)) },
        )
    }
}
