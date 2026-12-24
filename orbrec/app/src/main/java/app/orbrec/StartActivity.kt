package app.orbrec

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Has no screen of its own. Asks for what a recording needs, then lets the service record. */
class StartActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { askForScreen() }

    private val screen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) RecorderService.start(this, result.resultCode, data)
        finish()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state != null) return // The answer to the question that is still open comes by itself.
        if (Status.state.value != State.Idle) { finish(); return }
        val missing = buildList {
            if (SettingsStore.get(this@StartActivity).value.sound) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) askForScreen() else permissions.launch(missing.toTypedArray())
    }

    private fun askForScreen() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // Without this newer Android versions offer to record one single app, and leave out what lies around it.
        val intent = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else manager.createScreenCaptureIntent()
        try {
            screen.launch(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "This phone does not allow screen recording", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
