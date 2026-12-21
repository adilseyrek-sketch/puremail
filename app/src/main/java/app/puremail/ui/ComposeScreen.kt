@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import app.puremail.data.MessageEntity
import com.mohamedrejeb.richeditor.model.RichTextState
import com.mohamedrejeb.richeditor.model.rememberRichTextState
import com.mohamedrejeb.richeditor.ui.BasicRichTextEditor
import org.jsoup.Jsoup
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
import androidx.compose.material.icons.filled.Save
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
    // Eigener Text mit Formatierung; Signatur und Zitat stehen getrennt darunter
    val editor = rememberRichTextState()
    var undoHtml by rememberSaveable { mutableStateOf<String?>(null) }
    // Zitierte bzw. weitergeleitete Nachricht als HTML und als Text (nicht im gespeicherten Zustand: kann groß sein)
    var quoteHtml by remember { mutableStateOf("") }
    var quotePlain by remember { mutableStateOf("") }
    var quoteLoaded by remember { mutableStateOf(false) }
    var includeQuote by rememberSaveable { mutableStateOf(true) }
    var showQuote by remember { mutableStateOf(false) }
    var sig by remember { mutableStateOf("") }
    var linkDialog by remember { mutableStateOf(false) }
    // Entwurf: Kennung aller Fassungen, Orte gespeicherter Fassungen auf dem Server
    var draftKey by rememberSaveable { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    var draftRefs by remember { mutableStateOf<List<MailRepository.DraftRef>>(emptyList()) }
    var draftAccountId by rememberSaveable { mutableStateOf(-1L) }
    var savingDraft by remember { mutableStateOf(false) }
    var initialEditorText by rememberSaveable { mutableStateOf("") }
    var initialAttachments by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var attachments by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var inReplyTo by rememberSaveable { mutableStateOf<String?>(null) }
    var references by rememberSaveable { mutableStateOf<String?>(null) }
    var prefilled by rememberSaveable { mutableStateOf(false) }
    var prefillDone by rememberSaveable { mutableStateOf(false) }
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
        if (mode == "draft") {
            try {
                val d = repo.loadDraft(msgId)
                if (d != null) {
                    val m = d.message
                    val h = d.headers
                    accountId = m.accountId
                    subject = m.subject
                    to = h?.to ?: m.toText
                    cc = h?.cc ?: ""
                    bcc = h?.bcc ?: ""
                    showCc = cc.isNotBlank() || bcc.isNotBlank()
                    inReplyTo = h?.inReplyTo
                    references = h?.references
                    h?.key?.let { draftKey = it }
                    attachments = d.attachments.map { it.toString() }
                    draftRefs = listOf(MailRepository.DraftRef(m.accountId, m.folder, m.uid))
                    draftAccountId = m.accountId
                    // eigener Text in den Editor; Signatur und Zitat stehen getrennt
                    val html = m.bodyHtml
                    if (!html.isNullOrBlank()) {
                        val doc = Jsoup.parse(html)
                        val own = doc.selectFirst("div.pm-body")
                        editor.setHtml(own?.html() ?: doc.body().html())
                    } else {
                        editor.setText(m.bodyText ?: "")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = friendly(e)
            }
            initialTo = to
            initialSubject = subject
            initialEditorText = editor.annotatedString.text
            initialAttachments = attachments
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
            if (mode == "forward") {
                subject = withPrefix(m.subject, "Fwd: ", Regex("^(fwd|fw|wg):", RegexOption.IGNORE_CASE))
            } else {
                to = m.fromAddr
                subject = withPrefix(m.subject, "Re: ", Regex("^(re|aw):", RegexOption.IGNORE_CASE))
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
        initialTo = to
        initialSubject = subject
        prefillDone = true
    }

    // Zitat bzw. weitergeleitete Nachricht aufbauen (HTML bleibt erhalten)
    LaunchedEffect(Unit) {
        if (quoteLoaded || mode == "new" || msgId < 0) return@LaunchedEffect
        quoteLoaded = true
        try {
            val m = repo.loadBody(msgId) ?: return@LaunchedEffect
            if (mode == "draft") {
                // Zitat eines in PUREMAIL gespeicherten Entwurfs wiederherstellen
                val q = m.bodyHtml?.let { Jsoup.parse(it).selectFirst("div.pm-quote") }
                if (q != null) {
                    quoteHtml = q.html()
                    quotePlain = "\n\n" + htmlToText(q.html())
                }
            } else {
                val q = buildQuote(m, mode == "forward")
                quoteHtml = q.first
                quotePlain = q.second
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = friendly(e)
        }
    }

    // Signatur des gewählten Absenders (wird unter dem eigenen Text angezeigt und mitgesendet)
    LaunchedEffect(accountId, accounts.size) {
        sig = if (accounts.any { it.id == accountId }) repo.signatureBlock(accountId) else ""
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
    val dirty = editor.annotatedString.text != initialEditorText || to != initialTo || subject != initialSubject ||
        attachments != initialAttachments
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
                    composeOutgoing(
                        to, cc, bcc, subject, editor.toHtml(), editor.toText(), sig,
                        if (includeQuote) quoteHtml else "", if (includeQuote) quotePlain else "",
                        inReplyTo, references, attachments.map { Uri.parse(it) }
                    )
                )
                Toast.makeText(ctx, T.s(R.string.sent_toast), Toast.LENGTH_SHORT).show()
                if (draftRefs.isNotEmpty() || draftAccountId > 0) {
                    repo.discardDraftLater(draftRefs, draftKey, if (draftAccountId > 0) draftAccountId else null)
                }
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

    fun currentDraft(): Draft = composeOutgoing(
        to, cc, bcc, subject, editor.toHtml(), editor.toText(), sig,
        if (includeQuote) quoteHtml else "", if (includeQuote) quotePlain else "",
        inReplyTo, references, attachments.map { Uri.parse(it) }
    )

    /** Als Entwurf im Entwürfe-Ordner speichern; [then] läuft nach Erfolg. */
    fun saveDraft(then: () -> Unit = {}) {
        val acc = accounts.firstOrNull { it.id == accountId } ?: accounts.firstOrNull()
        if (acc == null) {
            error = T.s(R.string.err_no_account)
            return
        }
        error = null
        savingDraft = true
        scope.launch {
            try {
                val ref = repo.saveDraft(acc.id, currentDraft(), draftKey, draftRefs)
                draftRefs = listOfNotNull(ref)
                draftAccountId = acc.id
                initialEditorText = editor.annotatedString.text
                initialTo = to
                initialSubject = subject
                initialAttachments = attachments
                Toast.makeText(ctx, T.s(R.string.draft_saved), Toast.LENGTH_SHORT).show()
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = T.s(R.string.draft_save_failed, friendly(e))
            } finally {
                savingDraft = false
            }
        }
    }

    fun translateBody(target: String) {
        scope.launch {
            trBusy = true
            error = null
            try {
                val lang = TranslationService.detect(editor.annotatedString.text)
                if (lang == null) {
                    error = T.s(R.string.err_text_lang_unknown)
                } else if (lang == target) {
                    error = T.s(R.string.text_already_in, langName(target))
                } else {
                    // Formatierung bleibt erhalten: nur die Textteile des HTML werden übersetzt
                    val before = editor.toHtml()
                    val translated = TranslationService.translateHtml(before, lang, target)
                    undoHtml = before
                    editor.setHtml(translated)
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
        "draft" -> T.s(R.string.draft)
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
                    IconButton(onClick = { saveDraft() }, enabled = !savingDraft && !sending) {
                        Icon(Icons.Filled.Save, contentDescription = T.s(R.string.save_draft))
                    }
                    IconButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Filled.AttachFile, contentDescription = T.s(R.string.add_attachment))
                    }
                    IconButton(onClick = { trMenu = true }, enabled = editor.annotatedString.text.isNotBlank() && !trBusy) {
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
        },
        bottomBar = {
            FormatBar(editor, onLink = { linkDialog = true })
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            if (sending || trBusy || savingDraft) LinearProgressIndicator(Modifier.fillMaxWidth())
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

            val undo = undoHtml
            if (undo != null) {
                TextButton(onClick = {
                    editor.setHtml(undo)
                    undoHtml = null
                }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(T.s(R.string.undo_translation)) }
            }

            RichBodyField(
                state = editor,
                placeholder = T.s(R.string.write_message),
                onFocus = { fieldFocus("") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(16.dp)
            )
            // Signatur (aus den Einstellungen)
            if (sig.isNotBlank()) {
                Text(
                    sig.trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            // Zitierte bzw. weitergeleitete Nachricht mit Originalformatierung
            if (quoteHtml.isNotBlank()) {
                HorizontalDivider(Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = includeQuote, onCheckedChange = { includeQuote = it })
                    Text(
                        T.s(if (mode == "forward") R.string.quote_include_forward else R.string.quote_include),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { showQuote = !showQuote }) {
                        Text(T.s(if (showQuote) R.string.quote_hide else R.string.quote_show))
                    }
                }
                if (showQuote) {
                    val appDark = isAppDark(repo)
                    val darkMail = repo.prefs.darkMail.flow.collectAsState().value
                    val loadImages = repo.prefs.loadImages.flow.collectAsState().value
                    HtmlView(
                        quoteHtml, loadImages, appDark && darkMail,
                        Modifier.fillMaxWidth().height(420.dp).padding(horizontal = 8.dp)
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (linkDialog) {
        LinkDialog(editor, onDone = { linkDialog = false })
    }

    if (showDiscard) {
        AlertDialog(
            onDismissRequest = { showDiscard = false },
            title = { Text(T.s(R.string.discard_title)) },
            text = { Text(T.s(R.string.discard_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscard = false
                    saveDraft { nav.popBackStack() }
                }) { Text(T.s(R.string.save_draft)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showDiscard = false }) { Text(T.s(R.string.keep_editing)) }
                    TextButton(onClick = {
                        showDiscard = false
                        nav.popBackStack()
                    }) { Text(T.s(R.string.discard)) }
                }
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

// ------------------------------------------------------------------ Formatierter Text

private fun esc(t: String): String = org.jsoup.nodes.Entities.escape(t)

/**
 * Zitat (Antwort) bzw. weitergeleitete Nachricht als HTML und als Text.
 * Das HTML der Originalmail bleibt erhalten; nur Skripte werden entfernt.
 */
internal fun buildQuote(m: MessageEntity, forward: Boolean): Pair<String, String> {
    val plain = if (!m.bodyText.isNullOrBlank()) m.bodyText ?: "" else htmlToText(m.bodyHtml)
    val origHtml = m.bodyHtml
    val inner = if (!origHtml.isNullOrBlank()) {
        val doc = Jsoup.parse(origHtml)
        doc.select("script").remove()
        doc.body().html()
    } else {
        "<div>" + esc(plain).replace("\n", "<br>") + "</div>"
    }
    val who = if (m.fromName.isNotBlank()) m.fromName + " <" + m.fromAddr + ">" else m.fromAddr
    val date = fullDate(m.date)
    return if (forward) {
        val lines = listOf(
            T.s(R.string.fwd_header),
            T.s(R.string.hdr_from) + ": " + who,
            T.s(R.string.hdr_date) + ": " + date,
            T.s(R.string.hdr_subject) + ": " + m.subject,
            T.s(R.string.hdr_to) + ": " + m.toText
        )
        val html = "<div><br><p style=\"margin:0\">" + lines.joinToString("<br>") { esc(it) } +
            "</p><br>" + inner + "</div>"
        val text = "\n\n" + lines.joinToString("\n") + "\n\n" + plain
        Pair(html, text)
    } else {
        val head = T.s(R.string.quote_header, date, who)
        val html = "<div><br><p style=\"margin:0\">" + esc(head) + "</p>" +
            "<blockquote style=\"margin:0 0 0 0.8ex;border-left:2px solid #ccc;padding-left:1ex\">" + inner +
            "</blockquote></div>"
        val text = "\n\n" + head + "\n" + plain.lines().joinToString("\n") { "> $it" }
        Pair(html, text)
    }
}

private val RGBA = Regex("""rgba\((\d+),\s*(\d+),\s*(\d+),\s*[\d.]+\)""")

/** Editor-HTML für Mailprogramme aufbereiten: Absätze ohne Zusatzabstand, Farben als #rrggbb. */
private fun mailHtml(editorHtml: String): String {
    val doc = Jsoup.parseBodyFragment(editorHtml)
    for (p in doc.select("p")) {
        val st = p.attr("style")
        p.attr("style", if (st.isBlank()) "margin:0" else "margin:0;" + st)
    }
    return RGBA.replace(doc.body().html()) { mr ->
        val (r, g, b) = mr.destructured
        String.format("#%02x%02x%02x", r.toInt(), g.toInt(), b.toInt())
    }
}

/** Ausgehende Mail: eigener Text (formatiert), Signatur, Zitat; als HTML und als Text. */
private fun composeOutgoing(
    to: String, cc: String, bcc: String, subject: String,
    userHtml: String, userText: String, sig: String,
    quoteHtml: String, quotePlain: String,
    inReplyTo: String?, references: String?, attachments: List<Uri>
): Draft {
    val sigHtml = if (sig.isBlank()) "" else
        "<div class=\"pm-sig\"><p style=\"margin:0\"><br>" + esc(sig.trim()).replace("\n", "<br>") + "</p></div>"
    val quote = if (quoteHtml.isBlank()) "" else "<div class=\"pm-quote\">" + quoteHtml + "</div>"
    val html = "<html><head><meta charset=\"UTF-8\"></head><body>" +
        "<div class=\"pm-body\">" + mailHtml(userHtml) + "</div>" + sigHtml + quote + "</body></html>"
    val text = userText.trimEnd() + sig + quotePlain
    return Draft(to, cc, bcc, subject, text, inReplyTo, references, attachments, html)
}

/** Textfeld mit Formatierung, ohne Rahmen, mit Platzhaltertext. */
@Composable
private fun RichBodyField(state: RichTextState, placeholder: String, onFocus: () -> Unit, modifier: Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp, color = MaterialTheme.colorScheme.onSurface)
    val hint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    LaunchedEffect(primary) { state.config.linkColor = primary }
    BasicRichTextEditor(
        state = state,
        textStyle = style,
        cursorBrush = SolidColor(primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = modifier.onFocusChanged { if (it.isFocused) onFocus() },
        decorationBox = { inner ->
            Box {
                if (state.annotatedString.text.isEmpty()) Text(placeholder, style = style, color = hint)
                inner()
            }
        }
    )
}

private val TEXT_COLORS = listOf(
    R.string.color_red to Color(0xFFD32F2F),
    R.string.color_orange to Color(0xFFEF6C00),
    R.string.color_green to Color(0xFF2E7D32),
    R.string.color_blue to Color(0xFF1565C0),
    R.string.color_purple to Color(0xFF6A1B9A),
    R.string.color_grey to Color(0xFF616161)
)

/** Leiste über der Tastatur: fett, kursiv, unterstrichen, durchgestrichen, Farbe, Listen, Link. */
@Composable
private fun FormatBar(state: RichTextState, onLink: () -> Unit) {
    val span = state.currentSpanStyle
    var colorMenu by remember { mutableStateOf(false) }
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .navigationBarsPadding()
                .imePadding()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FmtButton(Icons.Filled.FormatBold, T.s(R.string.fmt_bold), span.fontWeight == FontWeight.Bold) {
                state.toggleSpanStyle(SpanStyle(fontWeight = FontWeight.Bold))
            }
            FmtButton(Icons.Filled.FormatItalic, T.s(R.string.fmt_italic), span.fontStyle == FontStyle.Italic) {
                state.toggleSpanStyle(SpanStyle(fontStyle = FontStyle.Italic))
            }
            FmtButton(
                Icons.Filled.FormatUnderlined, T.s(R.string.fmt_underline),
                span.textDecoration?.contains(TextDecoration.Underline) == true
            ) { state.toggleSpanStyle(SpanStyle(textDecoration = TextDecoration.Underline)) }
            FmtButton(
                Icons.Filled.FormatStrikethrough, T.s(R.string.fmt_strike),
                span.textDecoration?.contains(TextDecoration.LineThrough) == true
            ) { state.toggleSpanStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) }
            Box {
                FmtButton(Icons.Filled.FormatColorText, T.s(R.string.fmt_color), span.color != Color.Unspecified) {
                    colorMenu = true
                }
                DropdownMenu(expanded = colorMenu, onDismissRequest = { colorMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(T.s(R.string.color_default)) },
                        onClick = {
                            if (span.color != Color.Unspecified) state.removeSpanStyle(SpanStyle(color = span.color))
                            colorMenu = false
                        }
                    )
                    for ((label, c) in TEXT_COLORS) {
                        DropdownMenuItem(
                            text = { Text(T.s(label)) },
                            leadingIcon = { Box(Modifier.size(18.dp).clip(CircleShape).background(c)) },
                            onClick = {
                                if (span.color != Color.Unspecified) state.removeSpanStyle(SpanStyle(color = span.color))
                                state.addSpanStyle(SpanStyle(color = c))
                                colorMenu = false
                            }
                        )
                    }
                }
            }
            FmtButton(Icons.Filled.FormatListBulleted, T.s(R.string.fmt_bullets), state.isUnorderedList) {
                state.toggleUnorderedList()
            }
            FmtButton(Icons.Filled.FormatListNumbered, T.s(R.string.fmt_numbers), state.isOrderedList) {
                state.toggleOrderedList()
            }
            FmtButton(
                if (state.isLink) Icons.Filled.LinkOff else Icons.Filled.Link,
                T.s(if (state.isLink) R.string.link_remove else R.string.link_insert),
                state.isLink
            ) { if (state.isLink) state.removeLink() else onLink() }
        }
    }
}

@Composable
private fun FmtButton(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        colors = if (active) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.iconButtonColors()
    ) { Icon(icon, contentDescription = label) }
}

/** Link einfügen: auf markierten Text oder als neuer Text an der Cursorstelle. */
@Composable
private fun LinkDialog(state: RichTextState, onDone: () -> Unit) {
    val hasSelection = remember { !state.selection.collapsed }
    var url by remember { mutableStateOf("https://") }
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(T.s(R.string.link_insert)) },
        text = {
            Column {
                if (!hasSelection) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, singleLine = true,
                        label = { Text(T.s(R.string.link_text)) }, modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = url, onValueChange = { url = it }, singleLine = true,
                    label = { Text(T.s(R.string.link_url)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = url.trim().length > "https://".length || (url.trim().contains('.') && !url.trim().endsWith("://")),
                onClick = {
                    val u = url.trim()
                    if (hasSelection) state.addLinkToSelection(u) else state.addLink(text.ifBlank { u }, u)
                    onDone()
                }
            ) { Text(T.s(R.string.insert)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(T.s(R.string.cancel)) } }
    )
}
