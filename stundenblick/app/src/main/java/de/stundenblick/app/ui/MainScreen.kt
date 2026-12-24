package de.stundenblick.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.stundenblick.app.App
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.notify.Notifier
import de.stundenblick.app.notify.Texts
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime

/** Replaced in tests to get a fixed time. */
var clock: () -> LocalDateTime = LocalDateTime::now

@Composable
fun MainScreen(app: App, revision: Int, requestedDate: LocalDate?, startTab: Int = 0, onDateShown: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    var selected by remember { mutableStateOf<Lesson?>(null) }
    val weeks by app.repository.weeks.collectAsStateWithLifecycle()
    val lessons = remember(weeks, revision) { app.repository.visible(cancelled = app.settings.showCancelled) }
    val changes = remember(weeks, revision) {
        app.repository.visible().filter { l -> l.end > clock() && l.kinds.any { it != Kind.INFO && it != Kind.EVENT } }
    }
    val now by produceState(clock()) {
        while (true) {
            delay(5_000)
            value = clock()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.allowed(app)) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(requestedDate) { if (requestedDate != null) tab = 0 }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.DateRange, null) }, label = { Text("Plan") })
                NavigationBarItem(
                    tab == 1, { tab = 1 },
                    { BadgedBox({ if (changes.isNotEmpty()) Badge { Text("${changes.size}") } }) { Icon(Icons.Default.Notifications, null) } }, label = { Text("Änderungen") },
                )
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Settings, null) }, label = { Text("Einstellungen") })
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (tab) {
                0 -> PlanScreen(app, revision, lessons, now, requestedDate, onDateShown) { selected = it }
                1 -> ChangesScreen(app, changes, now) { selected = it }
                else -> SettingsScreen(app, revision)
            }
        }
    }
    selected?.let { LessonSheet(app, it, now) { selected = null } }
}

@Composable
private fun ChangesScreen(app: App, changes: List<Lesson>, now: LocalDateTime, onSelect: (Lesson) -> Unit) {
    if (changes.isEmpty()) return Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Keine Änderungen. Alles läuft nach Plan.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Änderungen", style = MaterialTheme.typography.headlineMedium) }
        changes.groupBy { it.date }.forEach { (date, list) ->
            item { Text(Texts.day(date, now.toLocalDate()).let { if (date <= now.toLocalDate().plusDays(1)) "$it, ${Texts.longDay(date)}" else Texts.longDay(date) }, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium) }
            items(list) { l ->
                Column(Modifier.fillMaxWidth().clickable { onSelect(l) }) { LessonCard(app, l, now, showDifferences = true) }
            }
        }
    }
}
