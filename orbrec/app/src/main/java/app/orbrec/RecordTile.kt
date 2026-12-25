package app.orbrec

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Tile in the quick settings: starts and stops. */
class RecordTile : TileService() {
    private var watch: Job? = null

    override fun onStartListening() {
        watch = CoroutineScope(Dispatchers.Main).launch {
            Status.state.collect { state ->
                qsTile?.apply {
                    this.state = if (state == State.Idle) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
                    label = getString(R.string.tile)
                    if (Build.VERSION.SDK_INT >= 29) subtitle = if (state == State.Idle) "Tap to start" else "Tap to stop"
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() { watch?.cancel() }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        if (Status.state.value != State.Idle) { RecorderService.send(this, RecorderService.STOP); return }
        val intent = StartActivity.intent(this)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 9, intent, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }
}

/** Brings the ball back after the phone restarted or the app was updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val s = SettingsStore.get(context).value
        if (!s.ball) return
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && !s.ballAfterRestart) SettingsStore.get(context).update { it.copy(ball = false) }
        else RecorderService.showBall(context)
    }
}
