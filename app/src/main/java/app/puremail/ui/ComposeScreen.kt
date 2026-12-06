@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import app.puremail.R
import app.puremail.T
import app.puremail.folderLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.FilledIconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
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
    var prefillDone by rememberSaveable { mutableStateOf(false) }
    var sigApplied by rememberSaveable { mutableStateOf(false) }
    var currentSig by rememberSaveable { mutableStateOf("") }
    var initialBody by rememberSaveable { mutableStateOf("") }
    var initialTo by rememberSaveable { mutableStateOf(toArg) }
    var initialSubject by rememberSaveable { mutableStateOf("") }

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
            prefillDone = true
            return@LaunchedEffect
        }
        try {
            val m = repo.loadBody(msgId)
            if (m == null) {
                prefillDone = true
                return@LaunchedEffect
            }
            accountId = m.accountId
            val plain = if ((m.bodyText ?: "").isNotBlank()) m.bodyText ?: "" else htmlToText(m.bodyHtml)
            val quoted = plain.lines().joinToString("\n") { "> $it" }
            val who = if (m.fromName.isNotBlank()) m.fromName + " <" + m.fromAddr + ">" else m.fromAddr
            val date = fullDate(m.date)
            if (mode == "forward") {
                subject = withPrefix(m.subject, "Fwd: ", Regex("^(fwd|fw|wg):", RegexOption.IGNORE_CASE))
                body = "\n\n" + T.s(R.string.fwd_header) +
                    "\n" + T.s(R.string.hdr_from) + ": " + who +
                    "\n" + T.s(R.string.hdr_date) + ": " + date +
                    "\n" + T.s(R.string.hdr_subject) + ": " + m.subject +
                    "\n" + T.s(R.string.hdr_to) + ": " + m.toText + "\n\n" + plain
            } else {
                to = m.fromAddr
                subject = withPrefix(m.subject, "Re: ", Regex("^(re|aw):", RegexOption.IGNORE_CASE))
                body = "\n\n" + T.s(R.string.quote_header, date, who) + "\n" + quoted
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
        prefillDone = true
    }

    // Signatur einfügen, sobald Konto und Vorbelegung feststehen; bei Wechsel des Absenders austauschen
    LaunchedEffect(accountId, prefillDone) {
        if (!prefillDone || accounts.none { it.id == accountId }) return@LaunchedEffect
        val newSig = repo.signatureBlock(accountId)
        if (!sigApplied) {
            body = if (mode == "new" || msgId < 0) body + newSig else newSig + body
            sigApplied = true
            initialBody = body
            initialTo = to
            initialSubject = subject
        } else if (newSig != currentSig) {
            if (currentSig.isNotEmpty() && body.contains(currentSig)) {
                body = body.replaceFirst(currentSig, newSig)
            } else if (currentSig.isEmpty() && newSig.isNotEmpty()) {
                body = if (mode == "new" || msgId < 0) body + newSig else newSig + body
            }
            if (body.isNotEmpty() && initialBody.contains(currentSig) && currentSig.isNotEmpty()) {
                initialBody = initialBody.replaceFirst(currentSig, newSig)
            }
        }
        currentSig = newSig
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

    // Nur nachfragen, wenn wirklich etwas geändert wurde (vorbelegter Text und Signatur zählen nicht)
    val dirty = body != initialBody || to != initialTo || subject != initialSubject || attachments.isNotEmpty()
    BackHandler(enabled = dirty && !sending) { showDiscard = true }

    fun displayName(uriString: String): String {
        val uri = Uri.parse(uriString)
        var name = T.s(R.string.attachment)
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
            error = T.s(R.string.err_no_recipient)
            return
        }
        val acc = accounts.firstOrNull { it.id == accountId } ?: accounts.firstOrNull()
        if (acc == null) {
            error = T.s(R.string.err_no_account)
            return
        }
        sending = true
        scope.launch {
            try {
                repo.send(
                    acc.id,
                    Draft(to, cc, bcc, subject, body, inReplyTo, references, attachments.map { Uri.parse(it) })
                )
                Toast.makeText(ctx, T.s(R.string.sent_toast), Toast.LENGTH_SHORT).show()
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
                    error = T.s(R.string.err_text_lang_unknown)
                } else if (lang == target) {
                    error = T.s(R.string.text_already_in, langName(target))
                } else {
                    undoBody = body
                    body = TranslationService.translate(body, lang, target)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = T.s(R.string.translation_failed, friendly(e))
            } finally {
                trBusy = false
            }
        }
    }

    var trMenu by remember { mutableStateOf(false) }
    val langs = remember { TranslationService.supportedLanguages().sortedBy { langName(it) } }

    val screenTitle = when (mode) {
        "reply" -> T.s(R.string.reply)
        "replyall" -> T.s(R.string.reply_all)
        "forward" -> T.s(R.string.forward)
        else -> T.s(R.string.new_message)
    }
    val fieldFocus: (String) -> Unit = { focus = it }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        screenTitle,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (dirty && !sending) showDiscard = true else nav.popBackStack() }) {
                        Icon(Icons.Filled.Close, contentDescription = T.s(R.string.close))
                    }
                },
                actions = {
                    IconButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Filled.AttachFile, contentDescription = T.s(R.string.add_attachment))
                    }
                    IconButton(onClick = { trMenu = true }, enabled = body.isNotBlank() && !trBusy) {
                        Icon(Icons.Filled.Translate, contentDescription = T.s(R.string.translate_text))
                    }
                    DropdownMenu(expanded = trMenu, onDismissRequest = { trMenu = false }) {
                        for (l in langs) {
                            DropdownMenuItem(text = { Text(T.s(R.string.translate_to, langName(l))) }, onClick = {
                                trMenu = false
                                translateBody(l)
                            })
                        }
                    }
                    FilledIconButton(
                        onClick = { send() },
                        enabled = !sending,
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = T.s(R.string.send))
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
                Text(
                    err,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(12.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(12.dp)
                )
            }

            // Von
            val acc = accounts.firstOrNull { it.id == accountId }
            Box {
                FieldRow(
                    label = T.s(R.string.hdr_from),
                    modifier = if (accounts.size > 1) Modifier.clickable { fromMenu = true } else Modifier
                ) {
                    if (acc != null) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(acc.color)))
                        Spacer(Modifier.width(8.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        if (acc != null && acc.displayName.isNotBlank()) {
                            Text(acc.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                acc.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Text(acc?.email ?: "", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (accounts.size > 1) {
                        Icon(Icons.Filled.ExpandMore, contentDescription = T.s(R.string.choose_sender), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                DropdownMenu(expanded = fromMenu, onDismissRequest = { fromMenu = false }) {
                    for (a in accounts) {
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(a.displayName.ifBlank { a.email }, style = MaterialTheme.typography.bodyLarge)
                                    if (a.displayName.isNotBlank()) {
                                        Text(
                                            a.email,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            },
                            onClick = {
                                fromMenu = false
                                accountId = a.id
                            }
                        )
                    }
                }
            }

            RecipientField(
                T.s(R.string.hdr_to), to, { to = it }, { fieldFocus("to") },
                if (focus == "to") suggestions else emptyList(),
                { to = applySuggestion(to, it) },
                trailing = if (!showCc) {
                    { TextButton(onClick = { showCc = true }) { Text(T.s(R.string.cc_bcc)) } }
                } else null
            )
            if (showCc) {
                RecipientField(T.s(R.string.cc), cc, { cc = it }, { fieldFocus("cc") }, if (focus == "cc") suggestions else emptyList(), {
                    cc = applySuggestion(cc, it)
                })
                RecipientField(T.s(R.string.bcc), bcc, { bcc = it }, { fieldFocus("bcc") }, if (focus == "bcc") suggestions else emptyList(), {
                    bcc = applySuggestion(bcc, it)
                })
            }

            // Betreff
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlainField(
                    value = subject,
                    onValue = { subject = it },
                    placeholder = T.s(R.string.hdr_subject),
                    style = MaterialTheme.typography.titleMedium,
                    singleLine = true,
                    onFocus = { fieldFocus("") },
                    modifier = Modifier.weight(1f)
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (attachments.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (a in attachments) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(
                                displayName(a),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 8.dp)
                            )
                            IconButton(onClick = { attachments = attachments - a }) {
                                Icon(Icons.Filled.Close, contentDescription = T.s(R.string.remove_attachment), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            val undo = undoBody
            if (undo != null) {
                TextButton(onClick = {
                    body = undo
                    undoBody = null
                }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(T.s(R.string.undo_translation)) }
            }

            PlainField(
                value = body,
                onValue = { body = it },
                placeholder = T.s(R.string.write_message),
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                singleLine = false,
                onFocus = { fieldFocus("") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp).padding(16.dp)
            )
        }
    }

    if (showDiscard) {
        AlertDialog(
            onDismissRequest = { showDiscard = false },
            title = { Text(T.s(R.string.discard_title)) },
            text = { Text(T.s(R.string.discard_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscard = false
                    nav.popBackStack()
                }) { Text(T.s(R.string.discard)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscard = false }) { Text(T.s(R.string.keep_editing)) }
            }
        )
    }
}

/** Eine Zeile mit kleiner Beschriftung links (Von, An, Cc …) und Inhalt rechts, getrennt durch eine feine Linie. */
@Composable
private fun FieldRow(label: String, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(44.dp)
            )
            content()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** Eingabefeld ohne Rahmen, mit Platzhaltertext. */
@Composable
private fun PlainField(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    style: TextStyle,
    singleLine: Boolean,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    val color = MaterialTheme.colorScheme.onSurface
    BasicTextField(
        value = value,
        onValueChange = onValue,
        singleLine = singleLine,
        textStyle = style.copy(color = color),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            capitalization = if (keyboardType == KeyboardType.Email) KeyboardCapitalization.None else KeyboardCapitalization.Sentences
        ),
        modifier = modifier.onFocusChanged { if (it.isFocused) onFocus() },
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) {
                    Text(placeholder, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                }
                inner()
            }
        }
    )
}

@Composable
private fun RecipientField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    onFocus: () -> Unit,
    suggestions: List<Suggestion>,
    onPick: (Suggestion) -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Column {
        FieldRow(label) {
            PlainField(
                value = value,
                onValue = onValue,
                placeholder = "",
                style = MaterialTheme.typography.bodyLarge,
                singleLine = true,
                onFocus = onFocus,
                keyboardType = KeyboardType.Email,
                modifier = Modifier.weight(1f)
            )
            if (trailing != null) trailing()
        }
        if (suggestions.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                    .shadow(4.dp, RoundedCornerShape(12.dp))
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                for (s in suggestions) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(s) }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SenderAvatar(s.name ?: "", s.address, 32.dp)
                        Column(Modifier.padding(start = 12.dp)) {
                            val n = s.name
                            if (!n.isNullOrBlank()) Text(n, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                s.address,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
