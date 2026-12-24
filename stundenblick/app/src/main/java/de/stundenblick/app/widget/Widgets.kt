package de.stundenblick.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import androidx.core.widget.RemoteViewsCompat
import de.stundenblick.app.App
import de.stundenblick.app.MainActivity
import de.stundenblick.app.R
import de.stundenblick.app.data.Repository
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Timetable
import de.stundenblick.app.notify.Texts
import de.stundenblick.app.ui.Palette
import de.stundenblick.app.work.Scheduler
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Shows all lessons of a day in a scrollable list. */
class DayWidget : BaseWidget()

/** Shows the running lesson with a live countdown and the one after it. */
class NowWidget : BaseWidget()

abstract class BaseWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = Widgets.updateAll(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle?) = Widgets.updateAll(context)
    override fun onDeleted(context: Context, ids: IntArray) = WidgetPrefs.delete(context, ids)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Widgets.ACTION_REFRESH) {
            // Works even in the night pause, because the user asked for it.
            Scheduler.syncNow(context, forced = true)
            Widgets.updateAll(context, refreshing = true)
        } else super.onReceive(context, intent)
    }
}

object Widgets {
    private const val MAX_CELLS = 3
    const val ACTION_REFRESH = "de.stundenblick.app.REFRESH"

    fun ids(context: Context, type: Class<*>): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, type))

    fun updateAll(context: Context, refreshing: Boolean = false) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val repo = App.of(context).repository
        val now = LocalDateTime.now()
        ids(context, DayWidget::class.java).forEach { manager.updateAppWidget(it, day(context, repo, it, WidgetPrefs.load(context, it), now, refreshing)) }
        ids(context, NowWidget::class.java).forEach { manager.updateAppWidget(it, now(context, repo, WidgetPrefs.load(context, it), now)) }
    }

    private class Look(context: Context, repo: Repository, val p: WidgetPrefs) {
        val dark = p.dark(context, repo.settings)
        val accent = repo.settings.accent.let { if (it == 0) 0xff3f51b5.toInt() else it }
        val accentText = if (dark) ColorUtils.blendARGB(accent, 0xffffffff.toInt(), .55f) else accent
        val background = (if (dark) 0xff1b1c20 else 0xffffffff).toInt().let { if (p.tint) ColorUtils.blendARGB(it, accent, .14f) else it }
        val text = (if (dark) 0xfff2f2f5 else 0xff1a1b1f).toInt()
        val muted = (if (dark) 0xffb4b6bf else 0xff5c5f69).toInt()

        fun size(v: RemoteViews, id: Int, sp: Float) = v.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, sp * p.textPercent / 100f)
        fun text(v: RemoteViews, id: Int, s: CharSequence, color: Int, sp: Float) {
            v.setTextViewText(id, s)
            v.setTextColor(id, color)
            size(v, id, sp)
            v.setViewVisibility(id, if (s.isEmpty()) View.GONE else View.VISIBLE)
        }

        fun background(v: RemoteViews) {
            v.setInt(R.id.background, "setColorFilter", background)
            v.setInt(R.id.background, "setImageAlpha", p.opacity * 255 / 100)
        }
    }

    private fun openApp(context: Context, date: LocalDate): PendingIntent = PendingIntent.getActivity(
        context, 20_000 + date.toEpochDay().toInt(),
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DATE, date.toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun status(repo: Repository, now: LocalDateTime): String {
        val s = repo.sync.value
        if (s.loginNeeded) return "Bitte neu anmelden"
        if (s.lastSuccess == 0L) return ""
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(s.lastSuccess), ZoneId.systemDefault())
        return (if (s.error != null) "Offline, Stand " else "Stand ") + (if (at.toLocalDate() == now.toLocalDate()) "" else Texts.shortDay(at.toLocalDate()) + " ") + Texts.clock(at)
    }

    // ---- Day list ----

    fun day(context: Context, repo: Repository, id: Int, p: WidgetPrefs, now: LocalDateTime, refreshing: Boolean = false): RemoteViews {
        val look = Look(context, repo, p)
        val all = repo.visible(cancelled = p.cancelled)
        val today = now.toLocalDate()
        val date = when (p.day) {
            WidgetDay.AUTO -> Timetable.dayToShow(all, now)
            WidgetDay.TODAY -> today
            WidgetDay.TOMORROW -> today.plusDays(1)
        }
        val lessons = all.filter { it.date == date }
        val shown = if (p.hidePast) lessons.filter { it.end > now } else lessons
        val v = RemoteViews(context.packageName, R.layout.widget_day)
        look.background(v)
        v.setViewVisibility(R.id.header, if (p.header) View.VISIBLE else View.GONE)
        look.text(v, R.id.title, Texts.day(date, today).let { if (date <= today.plusDays(1)) "$it, ${Texts.shortDay(date)}" else it }, look.accentText, 16f)
        look.text(v, R.id.status, if (refreshing) "Wird aktualisiert …" else status(repo, now), look.muted, 11f)
        v.setInt(R.id.refresh, "setColorFilter", look.muted)
        v.setOnClickPendingIntent(
            R.id.refresh,
            PendingIntent.getBroadcast(context, 1, Intent(context, DayWidget::class.java).setAction(ACTION_REFRESH), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
        v.setOnClickPendingIntent(R.id.root, openApp(context, date))
        val empty = when {
            !repo.loggedIn.value -> "Tippe hier, um dich anzumelden."
            shown.isNotEmpty() -> ""
            lessons.isNotEmpty() -> "Für heute geschafft!"
            else -> repo.meta.holidayOn(date)?.name ?: if (repo.sync.value.lastSuccess == 0L) repo.sync.value.error ?: "Stundenplan wird geladen …" else "Kein Unterricht"
        }
        look.text(v, R.id.empty, empty, look.muted, 14f)
        v.setEmptyView(R.id.list, R.id.empty)
        // List rows cannot open the app by themselves, they fill in this template.
        v.setPendingIntentTemplate(
            R.id.list,
            PendingIntent.getActivity(
                context, 10_000, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
            ),
        )
        val items = RemoteViewsCompat.RemoteCollectionItems.Builder().setHasStableIds(false).setViewTypeCount(1)
        // Lessons that start together share a row, so that the same time is always at the same height.
        val rows = shown.groupBy { it.allDay to it.start }.values.flatMap { it.sortedBy(Lesson::cancelled).chunked(MAX_CELLS) }
        rows.forEachIndexed { i, r -> items.addItem(i.toLong(), row(context, repo, look, r, now)) }
        RemoteViewsCompat.setRemoteAdapter(context, v, id, R.id.list, items.build())
        return v
    }

    private fun row(context: Context, repo: Repository, look: Look, lessons: List<Lesson>, now: LocalDateTime): RemoteViews {
        val p = look.p
        val first = lessons.first()
        val v = RemoteViews(context.packageName, R.layout.widget_row)
        val running = lessons.any { !it.allDay && !it.cancelled && it.start <= now && it.end > now }
        val muted = lessons.all { it.cancelled || isPast(it, now) }
        val sameEnd = lessons.all { it.end == first.end }
        v.setViewVisibility(R.id.highlight, if (running) View.VISIBLE else View.INVISIBLE)
        v.setInt(R.id.highlight, "setColorFilter", look.accent)
        v.setInt(R.id.highlight, "setImageAlpha", if (look.dark) 90 else 36)
        v.setViewVisibility(R.id.times, if (p.time) View.VISIBLE else View.GONE)
        look.text(v, R.id.start, if (first.allDay) "Tag" else Texts.clock(first.start), if (muted) look.muted else look.text, 13f)
        look.text(v, R.id.end, if (first.allDay || !sameEnd) "" else Texts.clock(first.end), look.muted, 11f)
        // The launcher reuses rows, so cells of an earlier lesson have to go first.
        v.removeAllViews(R.id.cells)
        lessons.forEach { v.addView(R.id.cells, cell(context, repo, look, it, now, narrow = lessons.size > 1, showEnd = p.time && !sameEnd)) }
        v.setOnClickFillInIntent(R.id.row, Intent().putExtra(MainActivity.EXTRA_DATE, first.date.toString()))
        return v
    }

    private fun isPast(l: Lesson, now: LocalDateTime) = !l.allDay && l.end <= now

    private fun cell(context: Context, repo: Repository, look: Look, l: Lesson, now: LocalDateTime, narrow: Boolean, showEnd: Boolean): RemoteViews {
        val p = look.p
        val s = repo.settings
        val v = RemoteViews(context.packageName, R.layout.widget_cell)
        val dim = l.cancelled || isPast(l, now)
        v.setInt(R.id.strip, "setColorFilter", Palette.subject(l, s, look.accent))
        v.setInt(R.id.strip, "setImageAlpha", if (dim) 110 else 255)
        look.text(v, R.id.subject, Texts.subject(l, s, p.longNames), if (dim) look.muted else look.text, if (narrow) 14f else 15f)
        v.setInt(R.id.subject, "setPaintFlags", Paint.ANTI_ALIAS_FLAG or if (l.cancelled) Paint.STRIKE_THRU_TEXT_FLAG else 0)
        val details = listOf(
            if (showEnd) "bis ${Texts.clock(l.end)}" else "", if (p.room) l.roomText(false) else "", if (p.teacher) l.teacherText(s.longTeacher) else "",
        ).filter { it.isNotEmpty() }
        // A full name needs its own line in a narrow cell.
        val ownLine = narrow && s.longTeacher && p.teacher && details.size > 1 && l.teacherText(true).isNotEmpty()
        v.setInt(R.id.details, "setMaxLines", if (ownLine) 2 else 1)
        look.text(v, R.id.details, if (ownLine) details.dropLast(1).joinToString(" · ") + "\n" + details.last() else details.joinToString(" · "), look.muted, 12f)
        val kind = l.mainKind?.takeIf { it != Kind.INFO }
        val color = kind?.let { Palette.kind(it, look.dark) } ?: look.muted
        look.text(v, R.id.badge, if (narrow) "" else kind?.label.orEmpty(), color, 12f)
        look.text(v, R.id.badge_below, if (narrow) kind?.label.orEmpty() else "", color, 12f)
        return v
    }

    // ---- Now and next ----

    fun now(context: Context, repo: Repository, p: WidgetPrefs, now: LocalDateTime): RemoteViews {
        val look = Look(context, repo, p)
        val s = repo.settings
        val lessons = repo.visible(cancelled = false)
        val today = now.toLocalDate()
        val current = Timetable.current(lessons, now)
        val next = Timetable.next(lessons, now)
        val shown = current ?: next
        val v = RemoteViews(context.packageName, R.layout.widget_now)
        look.background(v)
        v.setOnClickPendingIntent(R.id.root, openApp(context, shown?.date ?: today))
        if (shown == null) {
            look.text(v, R.id.label, repo.meta.holidayOn(today)?.name.orEmpty(), look.accentText, 12f)
            look.text(v, R.id.subject, if (repo.loggedIn.value) "Kein Unterricht" else "Tippe zum Anmelden", look.text, 18f)
            listOf(R.id.details, R.id.badge, R.id.next, R.id.countdown).forEach { v.setViewVisibility(it, View.GONE) }
            return v
        }
        fun details(l: Lesson) = listOf(
            if (p.room) l.roomText(false) else "", if (p.teacher) l.teacherText(true) else "", if (p.time) Texts.time(l) else "",
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        val end = if (current != null) current.end else shown.start
        val left = Duration.between(now, end)
        look.text(
            v, R.id.label,
            when {
                current != null -> "Jetzt"
                shown.date == today -> "Als Nächstes"
                else -> Texts.day(shown.date, today)
            }, look.accentText, 12f,
        )
        look.text(v, R.id.subject, Texts.subject(shown, s, p.longNames), look.text, 20f)
        look.text(v, R.id.details, details(shown), look.muted, 13f)
        val kind = shown.mainKind?.takeIf { it != Kind.INFO }
        look.text(v, R.id.badge, kind?.label.orEmpty(), kind?.let { Palette.kind(it, look.dark) } ?: look.muted, 12f)
        // The launcher counts down by itself, so this is exact to the second without using battery.
        val counts = shown.date == today && left.toHours() < 12
        v.setViewVisibility(R.id.countdown, if (counts) View.VISIBLE else View.GONE)
        v.setTextColor(R.id.countdown, look.text)
        look.size(v, R.id.countdown, 20f)
        v.setChronometerCountDown(R.id.countdown, true)
        v.setChronometer(R.id.countdown, SystemClock.elapsedRealtime() + left.toMillis(), null, counts)
        val after = if (current != null) next?.takeIf { it.date == today } else Timetable.next(lessons, shown.start)?.takeIf { it.date == shown.date }
        val cancelledToday = if (p.cancelled) repo.visible().filter { it.cancelled && it.date == shown.date && it.end > now } else emptyList()
        val lines = listOfNotNull(
            after?.let { a -> "Danach ${Texts.subject(a, s, p.longNames)}" + (if (p.room && a.roomText(false).isNotEmpty()) " in ${a.roomText(false)}" else "") + " um ${Texts.clock(a.start)}" }
                ?: if (current != null) "Danach Schluss für heute" else null,
            cancelledToday.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Entfällt: ") { "${Texts.subject(it, s, p.longNames)} (${Texts.clock(it.start)})" },
        )
        look.text(v, R.id.next, lines.joinToString("\n"), look.muted, 12f)
        return v
    }
}
