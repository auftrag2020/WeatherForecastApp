package app.orbrec

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import app.orbrec.rec.Engine
import app.orbrec.rec.ShakeDetector
import app.orbrec.rec.rateToHold
import app.orbrec.rec.resolved
import app.orbrec.rec.resultText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.thread
import kotlin.math.sqrt

sealed interface State {
    data object Idle : State
    data class Countdown(val left: Int) : State
    data class Recording(val lengthMs: Long, val bytes: Long, val paused: Boolean, val info: String) : State
    data object Saving : State
}

/** What the recorder is doing, for the app and the tile. */
object Status {
    internal val flow = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = flow

    /** Goes up with every change to the saved recordings. */
    val saved = MutableStateFlow(0)
}

/** Shows the ball and records. Runs as long as one of the two is needed. */
class RecorderService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var ball: Ball
    private var projection: MediaProjection? = null
    private var engine: Engine? = null
    private var target: Pair<Uri, ParcelFileDescriptor>? = null
    private var countdown: CountdownView? = null
    private var awake: View? = null
    private var used = Settings()

    /** Refresh rate of the screen before Android's question came up. */
    private var rateBefore = 0
    private var slowest = 0
    private var fastest = 0
    private val store by lazy { SettingsStore.get(this) }
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val state get() = Status.state.value

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_RUNNING, "Ball and recording", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                NotificationChannel(CHANNEL_DONE, "Finished recordings", NotificationManager.IMPORTANCE_LOW),
            ),
        )
        ball = Ball(this, ::ballTapped, { stopRecording() }, ::ballHeld)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> begin(intent)
            STOP -> stopRecording()
            PAUSE -> pause()
            RESUME -> resume()
            REFRESH -> refresh()
            else -> {
                // Started from the background or by Android itself, which insists on a notification right away.
                if (state == State.Idle) foreground(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                refresh()
            }
        }
        return if (store.value.ball) START_STICKY else START_NOT_STICKY
    }

    // ---- Ball -------------------------------------------------------------------------------

    /** Brings ball, notification and the service itself in line with the settings and the state. */
    private fun refresh() {
        if (state != State.Idle) return
        val s = store.value
        if (s.ball && android.provider.Settings.canDrawOverlays(this) && foreground(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)) {
            ball.show(s, BallFace.READY)
        } else {
            ball.hide()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun ballTapped() {
        when (val now = state) {
            State.Idle -> act(store.value.ballTap)
            is State.Recording -> if (now.paused) resume() else stopRecording()
            else -> {}
        }
    }

    private fun ballHeld() {
        when (val now = state) {
            State.Idle -> act(store.value.ballHold)
            is State.Recording -> if (now.paused) stopRecording() else pause()
            else -> {}
        }
    }

    private fun act(action: BallAction) {
        when (action) {
            BallAction.RECORD -> { rateBefore = currentRate(); startActivity(StartActivity.intent(this)) }
            BallAction.OPEN -> startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            BallAction.HIDE -> { store.update { it.copy(ball = false) }; refresh() }
            BallAction.NOTHING -> {}
        }
    }

    private fun ballForRecording() {
        when {
            !used.ball || !android.provider.Settings.canDrawOverlays(this) -> ball.hide()
            used.ballWhileRecording == BallWhileRecording.GONE -> ball.hide()
            used.ballWhileRecording == BallWhileRecording.TOUCHABLE -> ball.show(used, BallFace.RECORDING, visible = false)
            used.ballWhileRecording == BallWhileRecording.FAINT -> ball.show(used, BallFace.RECORDING, opacity = 22)
            else -> ball.show(used, BallFace.RECORDING)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ball.screenTurned()
    }

    // ---- Recording --------------------------------------------------------------------------

    private fun begin(intent: Intent) {
        if (state != State.Idle) return
        used = store.value.resolved(screenRate())
        // Android only hands over the screen to a service that has announced it.
        if (!foreground(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)) return fail(null)
        try {
            val answer = IntentCompat.getParcelableExtra(intent, "data", Intent::class.java)!!
            projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(intent.getIntExtra("code", Activity.RESULT_CANCELED), answer)!!.apply {
                registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() { stopRecording() }
                }, main)
            }
        } catch (e: Exception) {
            return fail(e)
        }
        ball.hide()
        count(used.countdown)
    }

    private fun count(left: Int) {
        if (left > 0) {
            Status.flow.value = State.Countdown(left)
            if (android.provider.Settings.canDrawOverlays(this)) {
                val view = countdown ?: CountdownView(this, used.ballColor).also {
                    it.total = used.countdown
                    val size = (140 * resources.displayMetrics.density).toInt()
                    windows.addView(it, overlayParams(size, size, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply { gravity = Gravity.CENTER })
                    countdown = it
                }
                view.number = left
            }
            main.postDelayed({ count(left - 1) }, COUNT, 1000)
        } else {
            Status.flow.value = State.Countdown(0)
            removeCountdown()
            if (used.vibrate) buzz(60)
            ballForRecording()
            // Gives the screen time to lose the ball, the countdown and the closing question.
            main.postDelayed(::record, COUNT, 350)
        }
    }

    private fun removeCountdown() {
        countdown?.let { windows.removeViewImmediate(it) }
        countdown = null
    }

    private fun record() {
        val e: Engine
        try {
            val file = Library.create(this, used.filePrefix).also { target = it }
            e = Engine(projection!!, used, file.second.fileDescriptor, main, ::stopRecording)
            val screen = screenSize()
            e.start(screen.x, screen.y, resources.configuration.densityDpi, screenRates())
        } catch (e: Exception) {
            return fail(e)
        }
        engine = e
        val spec = e.spec
        val info = "${spec.width} × ${spec.height}, ${if (spec.everyFrame) "up to " else ""}${spec.fps} fps"
        Status.flow.value = State.Recording(0, 0, false, info)
        foreground(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        slowest = currentRate()
        e.screenRate = slowest
        fastest = slowest
        val hold = rateToHold(spec, if (rateBefore > 0) rateBefore else currentRate(), screenRates())
        rateBefore = 0
        if ((used.keepScreenOn || hold != null) && android.provider.Settings.canDrawOverlays(this)) {
            val keepOn = if (used.keepScreenOn) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0
            val params = overlayParams(1, 1, keepOn or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            if (hold != null) params.preferredRefreshRate = hold.toFloat()
            awake = View(this).also { windows.addView(it, params) }
        }
        if (used.shakeToStop) {
            val sensors = getSystemService(SensorManager::class.java)
            shake.detector = ShakeDetector(used.shakeForce)
            sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(shake, it, SensorManager.SENSOR_DELAY_GAME) }
        }
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        main.postDelayed(::tick, TICK, 500)
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { if (used.stopWithScreen) stopRecording() }
    }

    private val shake = object : SensorEventListener {
        lateinit var detector: ShakeDetector
        override fun onSensorChanged(e: SensorEvent) {
            val (x, y, z) = e.values
            if (detector.add(sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH, SystemClock.elapsedRealtime())) stopRecording()
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun tick() {
        val e = engine ?: return
        val now = state as? State.Recording ?: return
        Status.flow.value = now.copy(lengthMs = e.lengthMs, bytes = e.bytes)
        val rate = currentRate()
        e.screenRate = rate
        slowest = minOf(slowest, rate)
        fastest = maxOf(fastest, rate)
        val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        when {
            used.maxMinutes > 0 && e.lengthMs >= used.maxMinutes * 60_000L -> stopRecording()
            used.maxMegabytes > 0 && e.bytes >= used.maxMegabytes * 1_000_000L -> stopRecording()
            free < 150_000_000 -> { toast("Storage is almost full, so the recording was stopped"); stopRecording() }
            else -> main.postDelayed(::tick, TICK, 500)
        }
    }

    private fun pause() {
        val now = state as? State.Recording ?: return
        if (now.paused) return
        engine!!.pause()
        Status.flow.value = now.copy(paused = true, lengthMs = engine!!.lengthMs)
        // Nothing is recorded during the break, so the ball can come out.
        if (used.ball && android.provider.Settings.canDrawOverlays(this)) ball.show(used, BallFace.PAUSED)
        foreground(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun resume() {
        val now = state as? State.Recording ?: return
        if (!now.paused) return
        ballForRecording()
        main.postDelayed({
            val still = state as? State.Recording
            if (still?.paused == true) {
                engine!!.resume()
                Status.flow.value = still.copy(paused = false)
                foreground(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            }
        }, COUNT, 250)
    }

    private fun stopRecording() {
        when (state) {
            is State.Countdown -> { release(); Status.flow.value = State.Idle; refresh() }
            is State.Recording -> {
                val e = engine!!
                val (uri, file) = target!!
                Status.flow.value = State.Saving
                engine = null
                target = null
                main.removeCallbacksAndMessages(TICK)
                main.removeCallbacksAndMessages(COUNT)
                getSystemService(SensorManager::class.java).unregisterListener(shake)
                unregisterReceiver(screenOff)
                awake?.let { windows.removeViewImmediate(it) }
                awake = null
                if (used.vibrate) buzz(120)
                thread(name = "save") {
                    val ok = try { e.stop() } catch (x: Exception) { Log.e(TAG, "Could not finish the video", x); false }
                    try { file.close() } catch (_: java.io.IOException) { }
                    if (ok) Library.publish(this, uri) else Library.delete(this, uri)
                    main.post { finished(if (ok) uri else null, e.soundWorks, e.averageFps) }
                }
            }
            else -> {}
        }
    }

    private fun finished(uri: Uri?, soundWorked: Boolean, fps: Int?) {
        release()
        Status.flow.value = State.Idle
        Status.saved.value++
        if (uri == null) toast("The recording could not be saved")
        else {
            toast(if (soundWorked) "Recording saved" else "Recording saved without sound, because Android refused access to it")
            getSystemService(NotificationManager::class.java).notify(ID_DONE, doneNotification(uri, fps))
            if (used.openAfter) try { startActivity(Library.playIntent(uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: android.content.ActivityNotFoundException) { }
        }
        refresh()
    }

    private fun fail(e: Exception?) {
        Log.e(TAG, "Recording could not start", e)
        target?.let { (uri, file) -> file.close(); Library.delete(this, uri) }
        target = null
        release()
        Status.flow.value = State.Idle
        toast("The recording could not start" + (e?.message?.let { ": $it" } ?: ""))
        refresh()
    }

    private fun release() {
        main.removeCallbacksAndMessages(COUNT)
        removeCountdown()
        val p = projection
        projection = null
        p?.stop()
    }

    override fun onDestroy() {
        if (state is State.Recording) stopRecording() else if (state is State.Countdown) { release(); Status.flow.value = State.Idle }
        ball.hide()
        super.onDestroy()
    }

    // ---- Notifications and small helpers ----------------------------------------------------

    private fun foreground(type: Int): Boolean = try {
        ServiceCompat.startForeground(this, ID_RUNNING, runningNotification(), type)
        true
    } catch (e: Exception) { // Android may forbid it when the app is in the background.
        Log.w(TAG, "No foreground service", e)
        false
    }

    private fun open() = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun command(action: String) =
        PendingIntent.getService(this, action.hashCode(), Intent(this, RecorderService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    private fun runningNotification(): Notification {
        val now = state
        val b = NotificationCompat.Builder(this, CHANNEL_RUNNING).setOngoing(true).setSilent(true).setContentIntent(open()).setColor(store.value.ballColor)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).setSmallIcon(R.drawable.ic_record)
        if (now is State.Recording) {
            b.addAction(R.drawable.ic_stop, "Stop", command(STOP))
            if (now.paused) b.setContentTitle("Recording paused").addAction(R.drawable.ic_record, "Resume", command(RESUME))
            else b.setContentTitle("Recording the screen").addAction(R.drawable.ic_pause, "Pause", command(PAUSE))
                .setUsesChronometer(true).setWhen(System.currentTimeMillis() - (engine?.lengthMs ?: 0))
            b.setContentText(now.info)
        } else {
            b.setContentTitle("OrbRec is ready").addAction(
                R.drawable.ic_record, "Record", PendingIntent.getActivity(this, 2, StartActivity.intent(this), PendingIntent.FLAG_IMMUTABLE),
            )
        }
        return b.build()
    }

    private fun doneNotification(uri: Uri, fps: Int?) = NotificationCompat.Builder(this, CHANNEL_DONE).setSmallIcon(R.drawable.ic_film).setColor(used.ballColor)
        .setContentTitle("Recording saved").setContentText(resultText(fps, slowest, fastest) ?: "Tap to watch").setAutoCancel(true)
        .setContentIntent(PendingIntent.getActivity(this, 3, Library.playIntent(uri), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .addAction(R.drawable.ic_film, "Share", PendingIntent.getActivity(this, 4, Library.shareIntent(uri), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .build()

    @Suppress("DEPRECATION")
    private fun buzz(ms: Long) = getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun Handler.postDelayed(work: () -> Unit, token: Any, delay: Long) = postDelayed(Runnable(work), token, delay)

    companion object {
        private const val TAG = "OrbRec"
        private const val CHANNEL_RUNNING = "running"
        private const val CHANNEL_DONE = "done"
        private const val ID_RUNNING = 1
        private const val ID_DONE = 2
        private val TICK = Any()
        private val COUNT = Any()

        private const val START = "start"
        const val STOP = "stop"
        const val PAUSE = "pause"
        const val RESUME = "resume"

        /** The settings of the ball changed. */
        const val REFRESH = "refresh"

        fun start(context: Context, code: Int, data: Intent) {
            context.startForegroundService(Intent(context, RecorderService::class.java).setAction(START).putExtra("code", code).putExtra("data", data))
        }

        /** For when the app is open or the service already runs. */
        fun send(context: Context, action: String) {
            context.startService(Intent(context, RecorderService::class.java).setAction(action))
        }

        /** Brings the ball back without the app being open. */
        fun showBall(context: Context) {
            try {
                context.startForegroundService(Intent(context, RecorderService::class.java))
            } catch (e: IllegalStateException) { // Not allowed from the background; the ball comes back when the app is opened.
                Log.w(TAG, "No ball from the background", e)
            }
        }
    }
}
