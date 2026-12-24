package de.stundenblick.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import de.stundenblick.app.net.Credentials
import de.stundenblick.app.ui.AppTheme
import de.stundenblick.app.ui.LoginScreen
import de.stundenblick.app.ui.MainScreen
import de.stundenblick.app.work.Scheduler
import de.stundenblick.app.work.Sync
import kotlinx.coroutines.launch
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private var requestedDate by mutableStateOf<LocalDate?>(null)
    private var scannedLogin by mutableStateOf<Credentials?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) read(intent)
        val app = App.of(this)
        setContent {
            // Reading the revision redraws everything as soon as a setting changes.
            val revision by app.settings.revision.collectAsStateWithLifecycle()
            val loggedIn by app.repository.loggedIn.collectAsStateWithLifecycle()
            AppTheme(app.settings) {
                if (loggedIn && scannedLogin == null) MainScreen(app, revision, requestedDate) { requestedDate = null }
                else key(scannedLogin) { LoginScreen(app, scannedLogin, canCancel = loggedIn) { scannedLogin = null } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    private fun read(intent: Intent) {
        intent.getStringExtra(EXTRA_DATE)?.let { d -> requestedDate = runCatching { LocalDate.parse(d) }.getOrNull() }
        intent.dataString?.let { scannedLogin = Credentials.fromQr(it) }
    }

    override fun onStart() {
        super.onStart()
        val app = App.of(this)
        if (!app.repository.loggedIn.value) return
        Scheduler.start(this)
        if (System.currentTimeMillis() - app.repository.sync.value.lastSuccess > FRESH_MS) lifecycleScope.launch { Sync.run(app) }
    }

    override fun onStop() {
        super.onStop()
        // Changed names, colours and the like show up on the home screen right away.
        Sync.refreshSurfaces(this)
    }

    companion object {
        const val EXTRA_DATE = "date"
        private const val FRESH_MS = 60_000L
    }
}
