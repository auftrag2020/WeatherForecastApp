package de.stundenblick.app.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import de.stundenblick.app.MainActivity
import de.stundenblick.app.R
import de.stundenblick.app.data.Repository
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.model.Timetable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Shows all notifications. Every kind has its own channel, so sound and vibration can differ. */
object Notifier {
    private const val QUIET = "quiet"
    private const val REMINDER = "reminder"
    private const val SUMMARY = "summary"
    private const val ONGOING = "ongoing"
    private const val ACCOUNT = "account"
    private const val GROUP = "changes"
    private const val ID_GROUP = 1
    private const val ID_REMINDER = 2
    private const val ID_SUMMARY = 3
    private const val ID_ONGOING = 4
    private const val ID_ACCOUNT = 5
    private const val MAX_SINGLE = 6

    private fun channel(k: Kind) = "kind_${k.name}"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val high = NotificationManager.IMPORTANCE_HIGH
        val normal = NotificationManager.IMPORTANCE_DEFAULT
        nm.createNotificationChannels(
            Kind.entries.map { NotificationChannel(channel(it), it.label, if (it.ordinal <= Kind.ADDED.ordinal) high else normal) } + listOf(
                NotificationChannel(REMINDER, "Erinnerung vor der Stunde", high),
                NotificationChannel(SUMMARY, "Tagesübersicht", normal),
                NotificationChannel(QUIET, "Während der Ruhezeit", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(ONGOING, "Aktuelle Stunde (dauerhaft)", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(ACCOUNT, "Anmeldung", normal),
            ),
        )
    }

    fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun open(context: Context, date: LocalDate? = null): PendingIntent {
        val i = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        date?.let { i.putExtra(MainActivity.EXTRA_DATE, it.toString()) }
        return PendingIntent.getActivity(context, date?.toEpochDay()?.toInt() ?: 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun builder(context: Context, channel: String, title: String, text: String, date: LocalDate? = null) =
        NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_stat).setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull()).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(context, date)).setAutoCancel(true)

    private fun post(context: Context, id: Int, n: Notification, tag: String? = null) {
        if (allowed(context)) context.getSystemService(NotificationManager::class.java).notify(tag, id, n)
    }

    /** Applies the user's choices and joins changes that belong together, such as both halves of a double lesson. */
    fun select(changes: List<Change>, repo: Repository): List<Change> {
        val s = repo.settings
        if (!s.notify) return emptyList()
        val subjects = s.subjects()
        val wanted = changes.filter { c ->
            subjects[c.lesson.subjectKey]?.let { it.hidden || it.muted } != true &&
                c.kinds.any { s.notifies(it) } && (!c.backToNormal || s.showBackToNormal)
        }
        val out = mutableListOf<Change>()
        for (c in wanted.sortedBy { it.lesson.start }) {
            val i = out.indexOfLast {
                it.kinds == c.kinds && it.backToNormal == c.backToNormal && it.previousStart == null && c.previousStart == null &&
                    Timetable.merge(listOf(it.lesson, c.lesson)).size == 1
            }
            if (i >= 0) out[i] = out[i].copy(lesson = Timetable.merge(listOf(out[i].lesson, c.lesson)).single()) else out += c
        }
        return out
    }

    fun showChanges(context: Context, repo: Repository, changes: List<Change>, now: LocalDateTime) {
        val list = select(changes, repo)
        if (list.isEmpty()) return
        val s = repo.settings
        val quiet = s.isQuiet(now.toLocalTime())
        fun channelOf(c: Change) = if (quiet) QUIET else channel(c.kinds.filter { s.notifies(it) }.minBy { it.ordinal })
        if (list.size <= MAX_SINGLE) list.forEach { c ->
            val n = builder(context, channelOf(c), Texts.title(c, s), Texts.body(c, repo.meta, now.toLocalDate()), c.lesson.date)
                .setGroup(GROUP).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).build()
            post(context, 0, n, tag = "change-${c.lesson.id}")
        }
        if (list.size == 1) return
        val style = NotificationCompat.InboxStyle()
        list.take(7).forEach { style.addLine("${Texts.day(it.lesson.date, now.toLocalDate())}: ${Texts.title(it, s)}") }
        if (list.size > 7) style.setSummaryText("+${list.size - 7} weitere")
        val first = list.first()
        val group = NotificationCompat.Builder(context, channelOf(first)).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("${list.size} Änderungen im Stundenplan").setContentText(Texts.title(first, s) + " …")
            .setStyle(style).setContentIntent(open(context, first.lesson.date)).setAutoCancel(true)
        if (list.size <= MAX_SINGLE) group.setGroup(GROUP).setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
        post(context, ID_GROUP, group.build())
    }

    fun showReminder(context: Context, repo: Repository, l: Lesson, now: LocalDateTime) {
        val s = repo.settings
        val room = l.roomText(false)
        val text = listOf(Texts.slotAndTime(l, repo.meta), l.teacherText(true), Texts.differences(l)).filter { it.isNotEmpty() }.joinToString("\n")
        val title = "Um ${Texts.clock(l.start)} Uhr: ${Texts.subject(l, s)}" + if (room.isEmpty()) "" else " in $room"
        val ms = java.time.Duration.between(now, l.end).toMillis().coerceAtLeast(60_000)
        post(context, ID_REMINDER, builder(context, REMINDER, title, text, l.date).setTimeoutAfter(ms).build())
    }

    fun showSummary(context: Context, repo: Repository, date: LocalDate, today: LocalDate) {
        val lessons = repo.visible().filter { it.date == date }
        if (lessons.isEmpty()) return
        val lines = lessons.map { l ->
            val name = Texts.subject(l, repo.settings)
            "${Texts.time(l)}  $name" + when {
                l.cancelled -> " (entfällt)"
                l.mainKind != null && l.mainKind != Kind.INFO -> " (${l.mainKind!!.label}${l.roomText(false).let { if (it.isEmpty()) "" else ", $it" }})"
                else -> l.roomText(false).let { if (it.isEmpty()) "" else ", $it" }
            }
        }
        val text = Texts.daySummary(lessons) + "\n" + lines.joinToString("\n")
        post(context, ID_SUMMARY, builder(context, SUMMARY, "${Texts.day(date, today)} in der Schule", text, date).build())
    }

    /** The permanent notification with the running lesson and a live countdown. */
    fun updateOngoing(context: Context, repo: Repository, now: LocalDateTime) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val lessons = repo.visible(cancelled = false)
        val current = Timetable.current(lessons, now)
        val next = Timetable.next(lessons, now)?.takeIf { it.date == now.toLocalDate() }
        val shown = current ?: next
        if (!repo.settings.ongoing || shown == null) return nm.cancel(ID_ONGOING)
        val s = repo.settings
        fun line(l: Lesson) = listOf(Texts.subject(l, s), l.roomText(false)).filter { it.isNotEmpty() }.joinToString(" · ")
        val until = if (current != null) current.end else next!!.start
        val n = builder(
            context, ONGOING, if (current != null) line(current) else "Gleich: ${line(next!!)}",
            if (current != null && next != null) "Danach ${line(next)} um ${Texts.clock(next.start)}" else Texts.time(shown), shown.date,
        ).setOngoing(true).setAutoCancel(false).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_STATUS)
            .setWhen(until.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
            .setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        post(context, ID_ONGOING, n.build())
    }

    fun showLoginNeeded(context: Context, message: String) =
        post(context, ID_ACCOUNT, builder(context, ACCOUNT, "Bitte neu anmelden", "$message\nBis dahin wird der Stundenplan nicht aktualisiert.").build())

    fun cancelAll(context: Context) = context.getSystemService(NotificationManager::class.java).cancelAll()

    fun showTest(context: Context, repo: Repository, now: LocalDateTime) {
        val day = now.toLocalDate().plusDays(1)
        val l = de.stundenblick.app.data.Demo.lessons(Timetable.monday(day), Timetable.monday(day).plusDays(1), day.minusDays(8))
            .first { Kind.SUBSTITUTION in it.kinds }.let { it.copy(start = day.atTime(it.start.toLocalTime()), end = day.atTime(it.end.toLocalTime())) }
        val n = builder(context, channel(Kind.SUBSTITUTION), "Test: " + Texts.title(Change(l, l.kinds), repo.settings), Texts.body(Change(l, l.kinds), repo.meta, now.toLocalDate()))
        post(context, 0, n.build(), tag = "test")
    }
}
