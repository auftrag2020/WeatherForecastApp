package de.stundenblick.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import de.stundenblick.app.App
import de.stundenblick.app.net.Credentials
import de.stundenblick.app.net.LoginException
import de.stundenblick.app.net.School
import de.stundenblick.app.net.ServerException
import de.stundenblick.app.net.UntisClient
import de.stundenblick.app.work.Scheduler
import de.stundenblick.app.work.Sync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private fun message(e: IOException) =
    if (e is LoginException || e is ServerException) e.message.orEmpty() else "Keine Verbindung zu WebUntis. Bist du online?"

@Composable
fun LoginScreen(app: App, scanned: Credentials?, canCancel: Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var schools by remember { mutableStateOf<List<School>?>(null) }
    var server by rememberSaveable { mutableStateOf(scanned?.server.orEmpty()) }
    var school by rememberSaveable { mutableStateOf(scanned?.school.orEmpty()) }
    var schoolName by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (e: IOException) {
                error = message(e)
            } finally {
                busy = false
            }
        }
    }

    fun login(c: Credentials) = run {
        app.repository.login(c)
        Sync.run(app)
        Scheduler.start(app)
        onDone()
    }

    fun fromQr(text: String) {
        val c = Credentials.fromQr(text)
        if (c == null) error = "Das ist kein WebUntis-Code. Er steht in WebUntis im Profil unter „Freigaben“." else login(c)
    }

    fun search() = run { schools = withContext(Dispatchers.IO) { UntisClient.searchSchools(query) } }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let(::fromQr) }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("StundenBlick", style = MaterialTheme.typography.headlineLarge)
                Text("Dein WebUntis-Stundenplan mit Widgets und Benachrichtigungen.", color = MaterialTheme.colorScheme.onSurfaceVariant)

                if (scanned != null) {
                    Text("Als ${scanned.user} an der Schule ${scanned.school} anmelden?", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { login(scanned) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Anmelden") }
                } else {
                    if (school.isEmpty() && !manual) {
                        OutlinedTextField(
                            query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Schule oder Ort suchen") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { if (query.trim().length > 2) search() },
                            trailingIcon = { IconButton(onClick = ::search, enabled = !busy && query.trim().length > 2) { Icon(Icons.Default.Search, "Suchen") } },
                        )
                        schools?.let { list ->
                            if (list.isEmpty()) Text("Keine Schule gefunden. Versuche es mit dem Ort.")
                            Card { list.forEach { s ->
                                ListItem({ Text(s.name) }, Modifier.clickable { server = s.server; school = s.loginName; schoolName = s.name; schools = null }, supportingContent = { Text(s.address) })
                            } }
                        }
                        TextButton(onClick = { manual = true }) { Text("Schule von Hand eintragen") }
                    } else {
                        if (manual) {
                            OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), label = { Text("Server, z. B. schule.webuntis.com") }, singleLine = true)
                            OutlinedTextField(school, { school = it }, Modifier.fillMaxWidth(), label = { Text("Schulname in WebUntis") }, singleLine = true)
                        } else Text(schoolName, style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { school = ""; server = ""; manual = false }) { Text("Andere Schule") }
                        OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Benutzername") }, singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                        OutlinedTextField(
                            password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Passwort") }, singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = { TextButton(onClick = { showPassword = !showPassword }) { Text(if (showPassword) "Verbergen" else "Zeigen") } },
                        )
                        Button(
                            onClick = {
                                val host = Credentials.cleanServer(server)
                                if (host.isEmpty()) error = "Die Server-Adresse stimmt nicht." else login(Credentials(host, school.trim(), user.trim(), password))
                            },
                            Modifier.fillMaxWidth(), enabled = !busy && server.isNotBlank() && school.isNotBlank() && user.isNotBlank() && password.isNotEmpty(),
                        ) { Text("Anmelden") }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("Anmeldung über Microsoft, IServ oder Ähnliches? Dann nimm den QR-Code: am PC in WebUntis dein Profil öffnen, „Freigaben“ und dort „Zugriff über Untis Mobile“ anzeigen.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        onClick = { scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setOrientationLocked(false).setPrompt("QR-Code aus WebUntis scannen")) },
                        Modifier.fillMaxWidth(), enabled = !busy,
                    ) { Text("QR-Code scannen") }
                    if (link == null) TextButton(onClick = { link = "" }) { Text("Link aus dem QR-Code einfügen") }
                    else OutlinedTextField(
                        link.orEmpty(), { link = it }, Modifier.fillMaxWidth(), label = { Text("untis://setschool?…") }, singleLine = true,
                        trailingIcon = { TextButton(onClick = { fromQr(link.orEmpty()) }, enabled = !busy) { Text("OK") } },
                    )
                }
                if (busy) CircularProgressIndicator(Modifier.size(28.dp).align(Alignment.CenterHorizontally))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (canCancel) TextButton(onClick = onDone) { Text("Abbrechen") }
                else TextButton(onClick = { run { app.repository.startDemo(); Sync.run(app); Scheduler.start(app) } }, enabled = !busy) { Text("Erst mal mit Beispieldaten ausprobieren") }
                Text(
                    "Deine Anmeldedaten bleiben verschlüsselt auf diesem Handy und gehen nur an WebUntis. Inoffizielle App, nicht von der Untis GmbH.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
