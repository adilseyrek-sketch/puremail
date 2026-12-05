@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import android.Manifest
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.puremail.data.Draft
import app.puremail.data.MailRepository
import app.puremail.data.Suggestion
import app.puremail.friendly
import app.puremail.fullDate
import app.puremail.htmlToText
import app.puremail.langName
import app.puremail.mail.TranslationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun lastToken(text: String): String {
    val idx = maxOf(text.lastIndexOf(','), text.lastIndexOf(';'))
    return (if (idx >= 0) text.substring(idx + 1) else text).trim()
}

private fun applySuggestion(old: String, s: Suggestion): String {
    val idx = maxOf(old.lastIndexOf(','), old.lastIndexOf(';'))
    val prefix = if (idx >= 0) old.substring(0, idx + 1) + " " else ""
    val name = s.name?.replace("\"", "")?.trim() ?: ""
    val formatted = if (name.isBlank() || name.equals(s.address, ignoreCase = true)) s.address else "\"" + name + "\" <" + s.address + ">"
    return prefix + formatted + ", "
}

private fun withPrefix(subject: String, prefix: String, pattern: Regex): String =
    if (pattern.containsMatchIn(subject.trim())) subject else prefix + subject

@Composable
fun ComposeScreen(
    repo: MailRepository,
    nav: NavHostController,
    mode: String,
    msgId: Long,
    toArg: String,
    accArg: Long
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts = repo.accountsState.collectAsState().value ?: emptyList()

    var accountId by rememberSaveable { mutableStateOf(accArg) }
    var to by rememberSaveable { mutableStateOf(toArg) }
    var cc by rememberSaveable { mutableStateOf("") }
    var bcc by rememberSaveable { mutableStateOf("") }
    var showCc by rememberSaveable { mutableStateOf(false) }
    var subject by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var undoBody by rememberSaveable { mutableStateOf<String?>(null) }
    var attachments by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var inReplyTo by rememberSaveable { mutableStateOf<String?>(null) }
    var references by rememberSaveable { mutableStateOf<String?>(null) }
    var prefilled by rememberSaveable { mutableStateOf(false) }

    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDiscard by remember { mutableStateOf(false) }
    var fromMenu by remember { mutableStateOf(false) }
    var trBusy by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<Suggestion>>(emptyList()) }

    val contactsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!repo.hasContactsPermission() && !repo.prefs.contactsAsked.flow.value) {
            repo.prefs.contactsAsked.set(true)
            contactsLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        attachments = attachments + uris.map { it.toString() }
    }

    LaunchedEffect(accounts.size) {
        if (accounts.isNotEmpty() && accounts.none { it.id == accountId }) accountId = accounts.first().id
    }

    LaunchedEffect(Unit) {
        if (prefilled) return@LaunchedEffect
        prefilled = true
        if (mode == "new" || msgId < 0) {
            showCc = false
            return@LaunchedEffect
        }
        try {
            val m = repo.loadBody(msgId) ?: return@LaunchedEffect
            accountId = m.accountId
            val plain = if ((m.bodyText ?: "").isNotBlank()) m.bodyText ?: "" else htmlToText(m.bodyHtml)
            val quoted = plain.lines().joinToString("\n") { "> $it" }
            val who = if (m.fromName.isNotBlank()) m.fromName + " <" + m.fromAddr + ">" else m.fromAddr
            val date = fullDate(m.date)
            if (mode == "forward") {
                subject = withPrefix(m.subject, "Fwd: ", Regex("^(fwd|fw|wg):", RegexOption.IGNORE_CASE))
                body = "\n\n---------- Weitergeleitete Nachricht ----------\nVon: " + who +
                    "\nDatum: " + date + "\nBetreff: " + m.subject + "\nAn: " + m.toText + "\n\n" + plain
            } else {
                to = m.fromAddr
                subject = withPrefix(m.subject, "Re: ", Regex("^(re|aw):", RegexOption.IGNORE_CASE))
                body = "\n\nAm " + date + " schrieb " + who + ":\n" + quoted
                inReplyTo = m.messageIdHeader
                references = m.referencesHeader
                if (mode == "replyall") {
                    val own = accounts.map { it.email.lowercase() }
                    cc = m.toText.split(',', ';')
                        .map { it.trim() }
                        .filter { it.isNotBlank() && !own.contains(it.lowercase()) && !it.equals(m.fromAddr, ignoreCase = true) }
                        .joinToString(", ")
                    showCc = cc.isNotBlank()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = friendly(e)
        }
    }

    val activeText = when (focus) {
        "to" -> to
        "cc" -> cc
        "bcc" -> bcc
        else -> ""
    }
    LaunchedEffect(focus, activeText) {
        val token = lastToken(activeText)
        if (focus.isNotEmpty() && token.isNotEmpty()) {
            delay(150)
            suggestions = repo.suggest(token)
        } else {
            suggestions = emptyList()
        }
    }

    val dirty = body.isNotBlank() && !(mode != "new" && body.startsWith("\n\n")) || to.isNotBlank() || subject.isNotBlank()
    BackHandler(enabled = dirty && !sending) { showDiscard = true }

    fun displayName(uriString: String): String {
        val uri = Uri.parse(uriString)
        var name = "Anhang"
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) name = c.getString(i) ?: name
            }
        }
        return name
    }

    fun send() {
        error = null
        if (to.isBlank()) {
            error = "Bitte einen Empfänger eingeben."
            return
        }
        val acc = accounts.firstOrNull { it.id == accountId } ?: accounts.firstOrNull()
        if (acc == null) {
            error = "Kein Konto vorhanden."
            return
        }
        sending = true
        scope.launch {
            try {
                repo.send(
                    acc.id,
                    Draft(to, cc, bcc, subject, body, inReplyTo, references, attachments.map { Uri.parse(it) })
                )
                Toast.makeText(ctx, "Gesendet", Toast.LENGTH_SHORT).show()
                nav.popBackStack()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = friendly(e)
            } finally {
                sending = false
            }
        }
    }

    fun translateBody(target: String) {
        scope.launch {
            trBusy = true
            error = null
            try {
                val lang = TranslationService.detect(body)
                if (lang == null) {
                    error = "Sprache des Textes nicht erkannt."
                } else if (lang == target) {
                    error = "Der Text ist bereits auf " + langName(target) + "."
                } else {
                    undoBody = body
                    body = TranslationService.translate(body, lang, target)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Übersetzung fehlgeschlagen: " + friendly(e)
            } finally {
                trBusy = false
            }
        }
    }

    var trMenu by remember { mutableStateOf(false) }
    val langs = remember { TranslationService.supportedLanguages().sortedBy { langName(it) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Neue Nachricht") },
                navigationIcon = {
                    IconButton(onClick = { if (dirty && !sending) showDiscard = true else nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
                actions = {
                    IconButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Filled.AttachFile, contentDescription = "Anhang hinzufügen")
                    }
                    IconButton(onClick = { trMenu = true }, enabled = body.isNotBlank() && !trBusy) {
                        Icon(Icons.Filled.Translate, contentDescription = "Text übersetzen")
                    }
                    DropdownMenu(expanded = trMenu, onDismissRequest = { trMenu = false }) {
                        for (l in langs) {
                            DropdownMenuItem(text = { Text("Übersetzen nach " + langName(l)) }, onClick = {
                                trMenu = false
                                translateBody(l)
                            })
                        }
                    }
                    IconButton(onClick = { send() }, enabled = !sending) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Senden")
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
        ) {
            if (sending || trBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val err = error
            if (err != null) {
                Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }

            if (accounts.size > 1) {
                val acc = accounts.firstOrNull { it.id == accountId }
                Row(
                    Modifier.fillMaxWidth().clickable { fromMenu = true }.padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Von: " + (acc?.email ?: ""))
                    DropdownMenu(expanded = fromMenu, onDismissRequest = { fromMenu = false }) {
                        for (a in accounts) {
                            DropdownMenuItem(text = { Text(a.email) }, onClick = {
                                fromMenu = false
                                accountId = a.id
                            })
                        }
                    }
                }
                HorizontalDivider()
            }

            RecipientField("An", to, { to = it }, { focus = "to" }, if (focus == "to") suggestions else emptyList()) {
                to = applySuggestion(to, it)
            }
            if (!showCc) {
                TextButton(onClick = { showCc = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Cc / Bcc")
                }
            } else {
                RecipientField("Cc", cc, { cc = it }, { focus = "cc" }, if (focus == "cc") suggestions else emptyList()) {
                    cc = applySuggestion(cc, it)
                }
                RecipientField("Bcc", bcc, { bcc = it }, { focus = "bcc" }, if (focus == "bcc") suggestions else emptyList()) {
                    bcc = applySuggestion(bcc, it)
                }
            }

            OutlinedTextField(
                value = subject,
                onValueChange = { subject = it },
                label = { Text("Betreff") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).onFocusChanged {
                    if (it.isFocused) focus = ""
                }
            )

            for (a in attachments) {
                AssistChip(
                    onClick = { attachments = attachments - a },
                    label = { Text(displayName(a)) },
                    leadingIcon = { Icon(Icons.Filled.Close, contentDescription = "Entfernen") },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            val undo = undoBody
            if (undo != null) {
                TextButton(onClick = {
                    body = undo
                    undoBody = null
                }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Übersetzung rückgängig machen") }
            }

            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("Nachricht") },
                minLines = 10,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).onFocusChanged {
                    if (it.isFocused) focus = ""
                }
            )
        }
    }

    if (showDiscard) {
        AlertDialog(
            onDismissRequest = { showDiscard = false },
            title = { Text("Nachricht verwerfen?") },
            text = { Text("Entwürfe werden in dieser Version nicht gespeichert.") },
            confirmButton = {
                TextButton(onClick = {
                    showDiscard = false
                    nav.popBackStack()
                }) { Text("Verwerfen") }
            },
            dismissButton = {
                TextButton(onClick = { showDiscard = false }) { Text("Weiter bearbeiten") }
            }
        )
    }
}

@Composable
private fun RecipientField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    onFocus: () -> Unit,
    suggestions: List<Suggestion>,
    onPick: (Suggestion) -> Unit
) {
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(label) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).onFocusChanged {
                if (it.isFocused) onFocus()
            }
        )
        for (s in suggestions) {
            Column(
                Modifier.fillMaxWidth().clickable { onPick(s) }.padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                val n = s.name
                if (!n.isNullOrBlank()) Text(n, style = MaterialTheme.typography.bodyMedium)
                Text(
                    s.address,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
