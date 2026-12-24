package de.stundenblick.app.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.stundenblick.app.App
import de.stundenblick.app.data.ReminderMode
import de.stundenblick.app.data.Repository
import de.stundenblick.app.data.Settings
import de.stundenblick.app.model.Lesson
import de.stundenblick.app.notify.ChangeDetector
import de.stundenblick.app.notify.Notifier
import de.stundenblick.app.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Downloads the timetable, reports changes and redraws everything outside the app. */
object Sync {
    suspend fun run(context: Context, extraWeek: LocalDate? = null): Boolean {
        val repo = App.of(context).repository
        val wasBlocked = repo.sync.value.loginNeeded
        val ok = repo.sync(extraWeek)
        val now = LocalDateTime.now()
        if (ok) report(context, repo, now)
        val state = repo.sync.value
        if (state.loginNeeded && !wasBlocked) Notifier.showLoginNeeded(context, state.error.orEmpty())
        refreshSurfaces(context)
        return ok
    }

    fun report(context: Context, repo: Repository, now: LocalDateTime) {
        val until = now.toLocalDate().plusDays(repo.settings.daysAhead.toLong())
        val (changes, seen) = ChangeDetector.detect(repo.seen, repo.weeks.value.values.flatten(), now, until)
        repo.seen = seen
        Notifier.showChanges(context, repo, changes, now)
    }

    fun refreshSurfaces(context: Context) {
        val repo = App.of(context).repository
        Widgets.updateAll(context)
        Notifier.updateOngoing(context, repo, LocalDateTime.now())
        Scheduler.scheduleTick(context)
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = App.of(applicationContext)
        val forced = inputData.getBoolean(FORCED, false)
        if (!app.repository.loggedIn.value || (!forced && Scheduler.isNight(app.settings, LocalTime.now()))) return Result.success()
        Sync.run(applicationContext)
        // The next regular run retries anyway; retrying here as well would only add load.
        return Result.success()
    }

    companion object {
        const val FORCED = "forced"
    }
}

/** Something that has to happen at a certain minute. */
sealed interface Due {
    val at: LocalDateTime

    data class Redraw(override val at: LocalDateTime) : Due
    data class Reminder(override val at: LocalDateTime, val lesson: Lesson) : Due
    data class Summary(override val at: LocalDateTime, val date: LocalDate) : Due
    data class Refresh(override val at: LocalDateTime) : Due
}

object Scheduler {
    private const val PERIODIC = "sync"
    private const val NOW = "sync-now"
    private const val MIN_PERIODIC = 15
    private val NIGHT_FROM = LocalTime.of(23, 0)
    private val NIGHT_TO = LocalTime.of(5, 0)

    fun isNight(s: Settings, t: LocalTime) = s.nightPause && Settings.inRange(t, NIGHT_FROM, NIGHT_TO)

    private fun constraints(s: Settings) = Constraints.Builder().setRequiredNetworkType(if (s.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build()

    /** Call after the login and after changed settings. */
    fun start(context: Context) {
        val s = App.of(context).settings
        val minutes = s.syncMinutes.coerceAtLeast(MIN_PERIODIC).toLong()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<SyncWorker>(minutes, TimeUnit.MINUTES).setConstraints(constraints(s)).build(),
        )
        scheduleTick(context)
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).apply { cancelUniqueWork(PERIODIC); cancelUniqueWork(NOW) }
        context.getSystemService(AlarmManager::class.java).cancel(pending(context))
    }

    fun syncNow(context: Context, forced: Boolean) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints(App.of(context).settings))
                .setInputData(androidx.work.workDataOf(SyncWorker.FORCED to forced)).build(),
        )
    }

    /** Everything that happens after [from], in no particular order. */
    fun upcoming(repo: Repository, from: LocalDateTime): List<Due> {
        val s = repo.settings
        val lessons = repo.visible(cancelled = false).filter { !it.allDay && it.date >= from.toLocalDate() && it.date <= from.toLocalDate().plusDays(4) }
        val out = mutableListOf<Due>(Due.Redraw(from.toLocalDate().plusDays(1).atStartOfDay()))
        lessons.forEach { out += Due.Redraw(it.start); out += Due.Redraw(it.end) }
        if (s.reminder != ReminderMode.OFF) {
            lessons.groupBy { it.date }.values.flatMap { day -> if (s.reminder == ReminderMode.FIRST) listOf(day.minBy { it.start }) else day }
                .forEach { out += Due.Reminder(it.start.minusMinutes(s.reminderMinutes.toLong()), it) }
        }
        if (s.summary) for (d in 0L..1L) {
            // From noon on the overview is about the next day.
            val at = from.toLocalDate().plusDays(d).atTime(s.summaryTime)
            out += Due.Summary(at, if (s.summaryTime < LocalTime.NOON) at.toLocalDate() else at.toLocalDate().plusDays(1))
        }
        // Android runs periodic work every 15 minutes at most. Shorter intervals use this alarm.
        if (s.syncMinutes < MIN_PERIODIC) {
            var at = from.plusMinutes(s.syncMinutes.toLong())
            if (isNight(s, at.toLocalTime())) at = at.toLocalDate().atTime(NIGHT_TO).let { if (it <= from) it.plusDays(1) else it }
            out += Due.Refresh(at)
        }
        return out.filter { it.at > from }
    }

    fun scheduleTick(context: Context) {
        val repo = App.of(context).repository
        if (!repo.loggedIn.value) return
        val at = upcoming(repo, LocalDateTime.now()).minOf { it.at }.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val am = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context))
    }

    private fun pending(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, TickReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Handles everything that came due since the last tick and plans the next one. */
    fun tick(context: Context, now: LocalDateTime) {
        val repo = App.of(context).repository
        if (!repo.loggedIn.value) return
        val sp = context.getSharedPreferences("scheduler", Context.MODE_PRIVATE)
        val last = LocalDateTime.ofInstant(Instant.ofEpochMilli(sp.getLong("tick", 0)), ZoneId.systemDefault())
        // Reminders that are long overdue (phone was off) are dropped.
        val since = maxOf(last, now.minusMinutes(10))
        sp.edit { putLong("tick", now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()) }
        for (d in upcoming(repo, since).filter { it.at <= now }) when (d) {
            is Due.Reminder -> if (d.lesson.start > now) Notifier.showReminder(context, repo, d.lesson, now)
            is Due.Summary -> Notifier.showSummary(context, repo, d.date, now.toLocalDate())
            is Due.Redraw, is Due.Refresh -> Unit
        }
        val age = System.currentTimeMillis() - repo.sync.value.lastSuccess
        if (age >= repo.settings.syncMinutes * 60_000L - 30_000) syncNow(context, forced = false)
        Sync.refreshSurfaces(context)
    }
}

class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                Scheduler.tick(context, LocalDateTime.now())
            } finally {
                result.finish()
            }
        }
    }
}

/** Alarms are lost after a restart or an update and are wrong after a clock change. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (App.of(context).repository.loggedIn.value) {
            Scheduler.start(context)
            Sync.refreshSurfaces(context)
        }
    }
}
