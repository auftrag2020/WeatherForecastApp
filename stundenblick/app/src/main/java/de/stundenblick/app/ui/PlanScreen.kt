package de.stundenblick.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.stundenblick.app.App
import de.stundenblick.app.data.StartView
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Timetable
import de.stundenblick.app.notify.Texts
import de.stundenblick.app.work.Sync
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private const val WEEKS_BACK = 4L
private const val WEEKS_TOTAL = 56
private val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.GERMAN)
private val dayName = DateTimeFormatter.ofPattern("EE", Locale.GERMAN)

@Composable
fun PlanScreen(app: App, revision: Int, lessons: List<Lesson>, now: LocalDateTime, requested: LocalDate?, onShown: () -> Unit, onSelect: (Lesson) -> Unit) {
    val s = app.settings
    val today = now.toLocalDate()
    val first = remember(today) { Timetable.monday(today).minusWeeks(WEEKS_BACK) }
    val perWeek = if (s.showWeekend) 7 else 5
    var week by rememberSaveable { mutableStateOf(s.startView == StartView.WEEK) }
    val scope = rememberCoroutineScope()
    val sync by app.repository.sync.collectAsStateWithLifecycle()
    val weeks by app.repository.weeks.collectAsStateWithLifecycle()
    val byDate = remember(lessons) { lessons.groupBy { it.date } }

    // One page per school day. A weekend that is switched off leads to the following Monday.
    fun pageOf(d: LocalDate): Int {
        val days = ChronoUnit.DAYS.between(first, d).toInt().coerceAtLeast(0)
        val inWeek = days % 7
        return ((days / 7) * perWeek + if (inWeek < perWeek) inWeek else perWeek).coerceAtMost(WEEKS_TOTAL * perWeek - 1)
    }
    fun dateOf(page: Int): LocalDate = first.plusDays((page / perWeek * 7 + page % perWeek).toLong())
    val pager = rememberPagerState(pageOf(requested ?: Timetable.dayToShow(lessons, now))) { WEEKS_TOTAL * perWeek }
    val date = dateOf(pager.currentPage)
    val monday = Timetable.monday(date)

    LaunchedEffect(requested) {
        requested?.let { pager.scrollToPage(pageOf(it)); onShown() }
    }
    LaunchedEffect(monday) { if (monday !in weeks) Sync.run(app, monday) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(monthFormat.format(date), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                val state = when {
                    sync.busy -> "Wird aktualisiert …"
                    sync.lastSuccess == 0L -> ""
                    else -> "Stand " + LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(sync.lastSuccess), java.time.ZoneId.systemDefault()).let { if (it.toLocalDate() == today) Texts.clock(it) else "${Texts.shortDay(it.toLocalDate())} ${Texts.clock(it)}" }
                }
                Text(state, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { scope.launch { pager.animateScrollToPage(pageOf(today)) } }) { Text("Heute") }
            TextButton(onClick = { week = !week }) { Text(if (week) "Tag" else "Woche") }
            IconButton(onClick = { scope.launch { Sync.run(app, monday) } }, enabled = !sync.busy) { Icon(Icons.Default.Refresh, "Aktualisieren") }
        }
        sync.error?.let {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), RoundedCornerShape(12.dp), MaterialTheme.colorScheme.errorContainer) {
                Text(it + if (sync.loginNeeded) " Melde dich in den Einstellungen ab und wieder an." else " Du siehst den zuletzt geladenen Stand.", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            if (week) Spacer(Modifier.width(36.dp))
            for (i in 0 until perWeek) {
                val d = monday.plusDays(i.toLong())
                DayTab(d, d == date && !week, d == today, byDate[d].orEmpty(), Modifier.weight(1f), isDark(s)) {
                    week = false
                    scope.launch { pager.animateScrollToPage(pageOf(d)) }
                }
            }
        }
        if (week) WeekGrid(app, monday, perWeek, byDate, now, onSelect, Modifier.weight(1f)) { delta ->
            scope.launch { pager.scrollToPage(pageOf(date.plusWeeks(delta.toLong()))) }
        } else HorizontalPager(pager, Modifier.weight(1f)) { page ->
            val d = dateOf(page)
            DayList(app, d, byDate[d].orEmpty(), Timetable.monday(d) in weeks, now, onSelect)
        }
    }
}

@Composable
private fun DayTab(d: LocalDate, selected: Boolean, today: Boolean, lessons: List<Lesson>, modifier: Modifier, dark: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val content = if (selected) c.onPrimary else if (today) c.primary else c.onSurface
    Column(
        modifier.padding(horizontal = 2.dp).clip(RoundedCornerShape(14.dp)).background(if (selected) c.primary else Color.Transparent).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(dayName.format(d).removeSuffix("."), style = MaterialTheme.typography.labelMedium, color = content)
        Text("${d.dayOfMonth}", style = MaterialTheme.typography.titleMedium, fontWeight = if (today) FontWeight.Bold else null, color = content)
        val kinds = lessons.mapNotNull { it.mainKind }.filter { it != Kind.INFO }.distinct().sorted().take(3)
        Row(Modifier.height(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            kinds.forEach { Box(Modifier.size(6.dp).background(if (selected) c.onPrimary else Color(Palette.kind(it, dark)), CircleShape)) }
        }
    }
}

@Composable
private fun DayList(app: App, date: LocalDate, lessons: List<Lesson>, loaded: Boolean, now: LocalDateTime, onSelect: (Lesson) -> Unit) {
    val holiday = app.repository.meta.holidayOn(date)
    val groups = remember(lessons) { Timetable.parallel(lessons) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(Texts.longDay(date), style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    lessons.isNotEmpty() -> Texts.daySummary(lessons)
                    holiday != null -> holiday.name
                    loaded -> "Kein Unterricht"
                    else -> "Noch nicht geladen"
                },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        itemsIndexed(groups) { i, group ->
            val l = group.first()
            val gap = groups.getOrNull(i - 1)?.takeIf { !it.first().allDay }?.let { g -> Duration.between(g.maxOf { it.end }, l.start).toMinutes() } ?: 0
            if (app.settings.showBreaks && gap in 15..600) Text(
                if (gap >= 45) "Freistunde, $gap Min." else "Pause, $gap Min.", Modifier.fillMaxWidth().padding(bottom = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            if (group.size > 1) ParallelCard(app, group, now, onSelect)
            else Box(Modifier.clip(RoundedCornerShape(16.dp)).clickable { onSelect(l) }) { LessonCard(app, l, now) }
        }
    }
}

@Composable
fun LessonCard(app: App, l: Lesson, now: LocalDateTime, showDifferences: Boolean = false) {
    val s = app.settings
    val c = MaterialTheme.colorScheme
    val dark = isDark(s)
    val running = !l.cancelled && !l.allDay && l.start <= now && l.end > now
    val past = l.end <= now
    val pad = if (s.compact) 6.dp else 12.dp
    Surface(
        Modifier.fillMaxWidth().alpha(if (past) .6f else 1f), RoundedCornerShape(16.dp),
        color = if (running) c.primaryContainer else c.surfaceContainer,
    ) {
        Column {
            Row(Modifier.padding(horizontal = 12.dp, vertical = pad), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(46.dp), horizontalAlignment = Alignment.End) {
                    if (l.allDay) Text("Tag") else {
                        Text(Texts.clock(l.start), fontWeight = FontWeight.Medium)
                        Text(Texts.clock(l.end), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    }
                }
                Box(Modifier.padding(horizontal = 12.dp).width(5.dp).height(if (s.compact) 32.dp else 40.dp).background(Color(Palette.subject(l, s, s.accent.takeIf { it != 0 } ?: 0xff3f51b5.toInt())), CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(
                        Texts.subject(l, s), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textDecoration = if (l.cancelled) TextDecoration.LineThrough else null,
                        color = if (l.cancelled) c.onSurfaceVariant else c.onSurface,
                    )
                    val details = listOf(
                        if (s.showRoom) l.roomText(false) else "", if (s.showTeacher) l.teacherText(s.longTeacher) else "",
                        if (s.showClass) l.classes.joinToString(", ") { it.short } else "",
                    ).filter { it.isNotEmpty() }.joinToString(" · ")
                    if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    val diff = Texts.differences(l)
                    if (showDifferences && diff.isNotEmpty()) Text(diff, style = MaterialTheme.typography.bodyMedium)
                    if (s.showInfo && l.info.isNotEmpty() && !s.compact) Text(l.info, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End) {
                    l.kinds.filter { it != Kind.INFO }.sorted().forEach { KindLabel(it, dark) }
                    if (running) Text("noch ${Duration.between(now, l.end).toMinutes() + 1} Min.", style = MaterialTheme.typography.labelMedium, color = c.onPrimaryContainer)
                }
            }
            if (running) LinearProgressIndicator(
                { Duration.between(l.start, now).seconds.toFloat() / Duration.between(l.start, l.end).seconds.coerceAtLeast(1) },
                Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Lessons at the same time, side by side in one card. The times stand where they stand on every other card.
 * When the lessons do not start and end together, the tiles are drawn to scale.
 */
@Composable
private fun ParallelCard(app: App, group: List<Lesson>, now: LocalDateTime, onSelect: (Lesson) -> Unit) {
    val s = app.settings
    val c = MaterialTheme.colorScheme
    val from = group.minOf { it.start }
    val to = group.maxOf { it.end }
    val same = group.all { it.start == from && it.end == to }
    val placed = lanes(group)
    val count = placed.maxOf { it.third }
    val shortest = group.minOf { Duration.between(it.start, it.end).toMinutes() }.coerceAtLeast(1)
    val scale = (((if (s.compact) 62f else 86f) + if (s.showTeacher && s.longTeacher) 16f else 0f) / shortest).coerceIn(.9f, 2.4f) * LocalDensity.current.fontScale.coerceAtLeast(1f)
    fun y(t: LocalDateTime) = (Duration.between(from, t).toMinutes() * scale).dp
    val pad = if (s.compact) 6.dp else 12.dp
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), color = c.surfaceContainer) {
        Row(Modifier.padding(start = 12.dp, end = 8.dp, top = pad, bottom = pad).then(if (same) Modifier.height(IntrinsicSize.Min) else Modifier)) {
            Box(Modifier.width(46.dp).alpha(if (to <= now) .6f else 1f).then(if (same) Modifier else Modifier.height(y(to)))) {
                if (same) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    Text(Texts.clock(from), fontWeight = FontWeight.Medium)
                    Text(Texts.clock(to), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                } else {
                    // Labels that would overlap are left out.
                    group.map { it.start }.distinct().sorted().fold(null as LocalDateTime?) { last, t ->
                        if (last != null && y(t) - y(last) < 22.dp || y(to) - y(t) < 40.dp) last else {
                            Text(Texts.clock(t), Modifier.align(Alignment.TopEnd).offset(y = y(t)), fontWeight = FontWeight.Medium)
                            t
                        }
                    }
                    Text(Texts.clock(to), Modifier.align(Alignment.BottomEnd), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
            }
            // Many parallel courses stay readable: they scroll sideways instead of getting ever narrower.
            val scroll = rememberScrollState()
            val tiles = Modifier.padding(start = 12.dp).weight(1f)
            if (same) Row(
                if (count > 3) tiles.fillMaxHeight().horizontalScroll(scroll) else tiles.fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                placed.forEach { (l) -> LessonTile(app, l, now, (if (count > 3) Modifier.width(104.dp) else Modifier.weight(1f)).fillMaxHeight(), onSelect) }
            } else BoxWithConstraints(tiles) {
                val width = if (count > 3) 110.dp else (maxWidth + 6.dp) / count
                Box(if (count > 3) Modifier.horizontalScroll(scroll) else Modifier) {
                    Box(Modifier.width(width * count - 6.dp).height(y(to))) {
                        placed.forEach { (l, lane) ->
                            LessonTile(app, l, now, Modifier.offset(width * lane, y(l.start)).width(width - 6.dp).height(y(l.end) - y(l.start)).padding(bottom = if (l.end < to) 4.dp else 0.dp), onSelect)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LessonTile(app: App, l: Lesson, now: LocalDateTime, modifier: Modifier, onSelect: (Lesson) -> Unit) {
    val s = app.settings
    val c = MaterialTheme.colorScheme
    val dark = isDark(s)
    val running = !l.cancelled && l.start <= now && l.end > now
    val color = Color(Palette.subject(l, s, s.accent.takeIf { it != 0 } ?: 0xff3f51b5.toInt()))
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.alpha(if (l.end <= now) .6f else 1f).clip(shape).background(color.copy(alpha = if (l.cancelled) .08f else if (dark) .34f else .18f))
            .then(if (running) Modifier.border(2.dp, c.primary, shape) else Modifier)
            .clickable { onSelect(l) }.padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(
            Texts.subject(l, s), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textDecoration = if (l.cancelled) TextDecoration.LineThrough else null, color = if (l.cancelled) c.onSurfaceVariant else c.onSurface,
        )
        // A full name needs its own line in a narrow tile.
        val details = listOf(if (s.showRoom) l.roomText(false) else "", if (s.showTeacher) l.teacherText(s.longTeacher) else "").filter { it.isNotEmpty() }
        (if (s.longTeacher) details else listOf(details.joinToString(" · "))).filter { it.isNotEmpty() }.forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        l.mainKind?.takeIf { it != Kind.INFO }?.let { KindLabel(it, dark, Modifier.padding(top = 4.dp)) }
        if (running) Text("noch ${Duration.between(now, l.end).toMinutes() + 1} Min.", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelMedium, color = c.primary, maxLines = 1)
    }
}

@Composable
fun KindLabel(k: Kind, dark: Boolean, modifier: Modifier = Modifier.padding(start = 8.dp)) = Text(
    k.label, modifier.padding(bottom = 2.dp).background(Color(Palette.kind(k, dark)).copy(alpha = .14f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    style = MaterialTheme.typography.labelMedium, color = Color(Palette.kind(k, dark)), maxLines = 1,
)

/** All days of a week side by side, drawn to scale. */
@Composable
private fun WeekGrid(app: App, monday: LocalDate, days: Int, byDate: Map<LocalDate, List<Lesson>>, now: LocalDateTime, onSelect: (Lesson) -> Unit, modifier: Modifier, onMove: (Int) -> Unit) {
    val s = app.settings
    val c = MaterialTheme.colorScheme
    val dark = isDark(s)
    val dates = (0 until days).map { monday.plusDays(it.toLong()) }
    val timed = dates.flatMap { byDate[it].orEmpty() }.filter { !it.allDay }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onMove(-1) }) { Text("‹ Vorige") }
            Text("${Texts.shortDay(dates.first())} – ${Texts.shortDay(dates.last())}", style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { onMove(1) }) { Text("Nächste ›") }
        }
        if (timed.isEmpty()) return@Column Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text(app.repository.meta.holidayOn(monday)?.name ?: "Kein Unterricht in dieser Woche", color = c.onSurfaceVariant)
        }
        val from = timed.minOf { it.start.hour * 60 + it.start.minute }
        val to = timed.maxOf { it.end.hour * 60 + it.end.minute }
        val scale = if (s.compact) 1.0f else 1.35f
        fun y(minute: Int) = ((minute - from) * scale).dp
        Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 8.dp)) {
            Box(Modifier.width(36.dp).height(y(to))) {
                timed.map { it.start.hour * 60 + it.start.minute }.distinct().sorted().fold(-100) { last, m ->
                    // Labels that would overlap are left out.
                    if ((m - last) * scale < 16) last else {
                        Text("%d:%02d".format(m / 60, m % 60), Modifier.offset(y = y(m)), fontSize = 11.sp, lineHeight = 14.sp, color = c.onSurfaceVariant)
                        m
                    }
                }
            }
            dates.forEach { d ->
                val list = byDate[d].orEmpty().filter { !it.allDay }
                BoxWithConstraints(Modifier.weight(1f).height(y(to)).background(if (d == now.toLocalDate()) c.surfaceContainer else Color.Transparent, RoundedCornerShape(8.dp))) {
                    lanes(list).forEach { (l, lane, count) ->
                        val start = l.start.hour * 60 + l.start.minute
                        val height = y(l.end.hour * 60 + l.end.minute) - y(start)
                        val color = Color(Palette.subject(l, s, s.accent.takeIf { it != 0 } ?: 0xff3f51b5.toInt()))
                        val kind = l.mainKind?.takeIf { it != Kind.INFO }
                        val width = maxWidth / count
                        Column(
                            Modifier.offset(x = width * lane, y = y(start)).width(width).heightIn(max = height).height(height).padding(1.dp).clip(RoundedCornerShape(8.dp))
                                .background(color.copy(alpha = if (l.cancelled) .08f else if (dark) .38f else .2f))
                                .border(if (kind != null) 2.dp else 0.dp, if (kind != null) Color(Palette.kind(kind, dark)) else Color.Transparent, RoundedCornerShape(8.dp))
                                .clickable { onSelect(l) }.alpha(if (l.end <= now) .6f else 1f).padding(horizontal = 5.dp, vertical = 3.dp),
                        ) {
                            Text(
                                Texts.subject(l, s, long = false), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textDecoration = if (l.cancelled) TextDecoration.LineThrough else null,
                            )
                            if (s.showRoom) Text(l.roomText(false), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (s.showTeacher && height > 50.dp) Text(l.teacherText(false), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (d == now.toLocalDate()) (now.hour * 60 + now.minute).takeIf { it in from..to }?.let {
                        Box(Modifier.offset(y = y(it)).fillMaxWidth().height(2.dp).background(c.error))
                    }
                }
            }
        }
    }
}

/** Puts lessons that overlap next to each other: lesson, lane, number of lanes. */
internal fun lanes(list: List<Lesson>): List<Triple<Lesson, Int, Int>> {
    val out = mutableListOf<Triple<Lesson, Int, Int>>()
    var group = mutableListOf<Pair<Lesson, Int>>()
    var groupEnd: LocalDateTime? = null
    fun flush() {
        val count = (group.maxOfOrNull { it.second } ?: 0) + 1
        group.forEach { out += Triple(it.first, it.second, count) }
        group = mutableListOf()
    }
    for (l in list.sortedWith(compareBy({ it.start }, { it.cancelled }, { it.end }))) {
        if (groupEnd != null && l.start >= groupEnd) {
            flush()
            groupEnd = null
        }
        val lane = generateSequence(0) { it + 1 }.first { n -> group.filter { it.second == n }.all { it.first.end <= l.start } }
        group += l to lane
        groupEnd = maxOf(groupEnd ?: l.end, l.end)
    }
    flush()
    return out
}
