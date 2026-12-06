@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.puremail.data.MailRepository
import app.puremail.friendly
import app.puremail.mail.Autoconfig
import app.puremail.mail.MicrosoftOAuth
import android.content.Intent
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.ui.platform.LocalContext
import app.puremail.mail.ServerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AddAccountScreen(repo: MailRepository, canGoBack: Boolean, onBack: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var imapHost by remember { mutableStateOf("") }
    var imapPort by remember { mutableStateOf("993") }
    var imapSec by remember { mutableStateOf("SSL") }
    var smtpHost by remember { mutableStateOf("") }
    var smtpPort by remember { mutableStateOf("587") }
    var smtpSec by remember { mutableStateOf("STARTTLS") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    fun fill(cfg: ServerConfig, mail: String) {
        imapHost = cfg.imapHost
        imapPort = cfg.imapPort.toString()
        imapSec = cfg.imapSecurity
        smtpHost = cfg.smtpHost
        smtpPort = cfg.smtpPort.toString()
        smtpSec = cfg.smtpSecurity
        username = if (cfg.usernameIsEmail) mail else mail.substringBefore('@')
        note = cfg.note
    }

    val ctx = LocalContext.current
    val msMode = MicrosoftOAuth.isMicrosoft(email) && !manual
    // Rücksprung aus dem Browser nach der Microsoft-Anmeldung.
    // Bewusst mit festem Schlüssel: das Zurücksetzen von result darf diese Verarbeitung nicht abbrechen.
    LaunchedEffect(Unit) {
        MicrosoftOAuth.result.filterNotNull().collect { uri ->
            MicrosoftOAuth.result.value = null
            busy = true
            error = null
            try {
                val hint = MicrosoftOAuth.pending.value?.loginHint ?: email.trim()
                val tokens = MicrosoftOAuth.finish(uri)
                val mail = tokens.email ?: hint
                repo.addOAuthAccount(mail, name.trim(), tokens)
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = friendly(e)
            } finally {
                busy = false
            }
        }
    }

    fun startMicrosoft() {
        val mail = email.trim()
        if (!MicrosoftOAuth.configured()) {
            error = "Die Microsoft-Anmeldung ist in dieser Version noch nicht freigeschaltet (Client-ID fehlt)."
            return
        }
        error = null
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, MicrosoftOAuth.begin(mail)))
        } catch (e: Exception) {
            error = "Kein Browser gefunden: " + friendly(e)
        }
    }

    fun submit() {
        val mail = email.trim()
        if (!mail.contains('@') || mail.startsWith("@") || mail.endsWith("@")) {
            error = "Bitte eine gültige E-Mail-Adresse eingeben."
            return
        }
        if (msMode) {
            startMicrosoft()
            return
        }
        if (password.isEmpty()) {
            error = "Bitte das Kennwort eingeben."
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                val cfg: ServerConfig = if (manual) {
                    ServerConfig(
                        imapHost.trim(), imapPort.toIntOrNull() ?: 993, imapSec,
                        smtpHost.trim(), smtpPort.toIntOrNull() ?: 587, smtpSec,
                        usernameIsEmail = username.trim() == mail,
                        appendSent = !(smtpHost.contains("gmail") || smtpHost.contains("outlook") || smtpHost.contains("office365"))
                    )
                } else {
                    val detected = Autoconfig.detect(mail)
                    fill(detected, mail)
                    detected
                }
                repo.addAccount(mail, name.trim(), password, cfg, if (manual) username.trim() else null)
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = friendly(e)
                manual = true
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Konto hinzufügen") },
                navigationIcon = {
                    if (canGoBack) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) { LogoBadge(96.dp) }
            Text(
                "E-Mail-Adresse und Kennwort genügen. Die Servereinstellungen werden automatisch ermittelt (nur IMAP).",
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("E-Mail-Adresse") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth()
            )
            if (msMode) {
                Text(
                    "Microsoft-Konto: Die Anmeldung erfolgt im Browser direkt bei Microsoft. PUREMAIL sieht dein Kennwort nicht.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Kennwort / App-Passwort") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Absendername, z. B. Vor- und Nachname") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            val n = note
            if (n != null) Text(n, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            val err = error
            if (err != null) Text(err, color = MaterialTheme.colorScheme.error)

            TextButton(onClick = { manual = !manual }) {
                Text(if (manual) "Manuelle Einstellungen ausblenden" else "Manuelle Einstellungen")
            }

            if (manual) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Benutzername") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Eingang (IMAP)", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = imapHost,
                    onValueChange = { imapHost = it },
                    label = { Text("IMAP-Server") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = imapPort,
                        onValueChange = { imapPort = it.filter { c -> c.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(110.dp)
                    )
                    FilterChip(selected = imapSec == "SSL", onClick = { imapSec = "SSL"; imapPort = "993" }, label = { Text("SSL/TLS") })
                    FilterChip(selected = imapSec == "STARTTLS", onClick = { imapSec = "STARTTLS"; imapPort = "143" }, label = { Text("STARTTLS") })
                }
                Text("Ausgang (SMTP)", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = smtpHost,
                    onValueChange = { smtpHost = it },
                    label = { Text("SMTP-Server") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = smtpPort,
                        onValueChange = { smtpPort = it.filter { c -> c.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(110.dp)
                    )
                    FilterChip(selected = smtpSec == "SSL", onClick = { smtpSec = "SSL"; smtpPort = "465" }, label = { Text("SSL/TLS") })
                    FilterChip(selected = smtpSec == "STARTTLS", onClick = { smtpSec = "STARTTLS"; smtpPort = "587" }, label = { Text("STARTTLS") })
                }
            }

            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Button(onClick = { submit() }, enabled = !busy) {
                    Text(if (msMode) "Mit Microsoft anmelden" else if (manual) "Prüfen und hinzufügen" else "Konto hinzufügen")
                }
                if (busy) {
                    CircularProgressIndicator(Modifier.padding(start = 16.dp))
                }
            }
        }
    }
}
