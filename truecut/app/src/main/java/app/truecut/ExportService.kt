package app.truecut

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media3.transformer.ExportException
import app.truecut.edit.Project
import app.truecut.edit.plan
import app.truecut.media.Probe
import app.truecut.media.Exported
import app.truecut.media.Exporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Float) : ExportState
    data class Done(val result: Exported) : ExportState
    /** [details] say exactly what happened, for whoever has to fix it. */
    data class Failed(val message: String, val details: String = "") : ExportState
}

/** Keeps the export running while the app is in the background or the screen is off. */
class ExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var shownPercent = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        notifications.createNotificationChannel(NotificationChannel("export", "Export", NotificationManager.IMPORTANCE_LOW))
        stayAwake()
        if (intent?.action == CANCEL) job?.cancel()
        val project = waiting
        waiting = null
        if (project != null && job?.isActive != true) job = scope.launch { export(project) }
        else if (job?.isActive != true) stopSelf()
        return START_NOT_STICKY
    }

    private fun stayAwake() {
        // Not with ServiceCompat: it removes types that it doesn't know yet, and Android ends apps that then have none.
        val types = listOfNotNull(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING.takeIf { Build.VERSION.SDK_INT >= 35 }, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        for (type in types) try { return startForeground(RUNNING, notification(maxOf(0, shownPercent)), type) } catch (e: RuntimeException) { Log.w("TrueCut", "Android refused the service type $type", e) }
        // The export still works then, as long as the app stays open.
    }

    private suspend fun export(project: Project) {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TrueCut:export")
        lock.acquire(6 * 60 * 60 * 1000L)
        try {
            val result = Exporter(applicationContext).export(project, SettingsStore.get(this).value) { p ->
                state.value = ExportState.Running(p)
                val percent = (p * 100).toInt()
                if (percent != shownPercent) { shownPercent = percent; notifications.notify(RUNNING, notification(percent)) }
            }
            state.value = ExportState.Done(result)
            finished("Your video is ready", "Saved in ${Library.FOLDER}")
        } catch (e: CancellationException) {
            if (state.value is ExportState.Running) state.value = ExportState.Idle
            throw e
        } catch (e: Throwable) {
            Log.e("TrueCut", "Export failed", e)
            state.value = ExportState.Failed(explain(e), details(this, project, e))
            finished("The export failed", explain(e))
        } finally {
            lock.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Android limits how long this kind of work may run in the background. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        state.value = ExportState.Failed("Android stopped the export because it ran for too long in the background. Keep the app open and try again.")
        job?.cancel()
        stopSelf()
    }

    override fun onDestroy() { scope.cancel() }

    private fun open() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun notification(percent: Int): Notification = NotificationCompat.Builder(this, "export")
        .setSmallIcon(R.drawable.ic_cut).setContentTitle("Exporting your video").setContentText("$percent %").setProgress(100, percent, false)
        .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open())
        .addAction(0, "Cancel", PendingIntent.getService(this, 1, Intent(this, ExportService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)).build()

    private fun finished(title: String, text: String) = notifications.notify(
        FINISHED, NotificationCompat.Builder(this, "export").setSmallIcon(R.drawable.ic_cut).setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(open()).build(),
    )

    companion object {
        private const val RUNNING = 1
        private const val FINISHED = 2
        private const val CANCEL = "cancel"
        private var waiting: Project? = null
        val state = MutableStateFlow<ExportState>(ExportState.Idle)

        fun start(context: Context, project: Project) {
            if (state.value is ExportState.Running) return
            waiting = project
            state.value = ExportState.Running(0f)
            context.getSystemService(NotificationManager::class.java).cancel(FINISHED)
            // The app is always open here, so no foreground service has to be promised. Breaking that promise would end the app.
            context.startService(Intent(context, ExportService::class.java))
        }

        fun cancel(context: Context) { context.startService(Intent(context, ExportService::class.java).setAction(CANCEL)) }

        fun explain(e: Throwable): String = when {
            e is ExportException && e.errorCode in 4000..4999 -> "Your phone's video encoder can't do this. Try another codec, or remove the edits that need re-encoding. (${e.errorCodeName})"
            e is ExportException && e.errorCode in 3000..3999 -> "Your phone can't read this video's format. (${e.errorCodeName})"
            e is ExportException -> "Something went wrong while exporting. (${e.errorCodeName})"
            e is SecurityException || e is java.io.FileNotFoundException -> "A video or the music can't be opened any more. It may have been moved or deleted."
            else -> e.message ?: "Something went wrong while exporting. (${e.javaClass.simpleName})"
        }

        /** The app, the phone, what was exported and the error. Without the names of files. */
        fun details(context: Context, p: Project, e: Throwable): String = buildString {
            appendLine("TrueCut ${version(context)}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            p.clips.forEach { c ->
                val f = Probe.facts(c.uri)
                val v = f?.video
                appendLine("Clip ${c.start / 1000}-${c.end / 1000} ms x${c.speed}: ${v?.width}x${v?.height} ${v?.fps} fps ${v?.mime} ${v?.bitrate} hdr=${v?.hdr} still=${v?.still}, sound ${f?.sound?.mime} ${f?.sound?.rate} ${f?.sound?.channels}")
            }
            appendLine("${p.captions.size} texts, ${p.overlays.size} overlays, ${p.sounds.size} sounds, frame ${p.frame}")
            try { plan(p, SettingsStore.get(context).value.codec, SettingsStore.get(context).value.fidelity, Probe::facts).let { appendLine("${it.picture}/${it.sound} ${it.width}x${it.height} ${it.fps} fps ${it.mimes} ${it.bitrate} hdr=${it.hdr}: ${it.pictureReasons + it.soundReasons}") } } catch (_: Exception) {}
            generateSequence(e) { it.cause }.take(6).forEach { cause ->
                appendLine("${cause.javaClass.name}: ${if (cause is ExportException) cause.errorCodeName + " " else ""}${cause.message}".replace(Regex("(content|file)://\\S+|/(storage|data)/\\S+"), "[file]"))
                cause.stackTrace.take(6).forEach { appendLine("  at $it") }
            }
        }

        fun version(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    }
}
