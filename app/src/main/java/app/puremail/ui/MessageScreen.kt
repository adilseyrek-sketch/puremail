@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.navigation.NavHostController
import app.puremail.data.MailRepository
import app.puremail.data.MessageEntity
import app.puremail.friendly
import app.puremail.fullDate
import app.puremail.htmlToText
import app.puremail.langName
import app.puremail.mail.AttachmentInfo
import app.puremail.mail.AttachmentJson
import app.puremail.mail.TranslationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun MessageScreen(repo: MailRepository, nav: NavHostController, id: Long) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<MessageEntity?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var imagesNow by remember { mutableStateOf(false) }
    var translated by remember { mutableStateOf<String?>(null) }
    var trInfo by remember { mutableStateOf<String?>(null) }
    var trBusy by remember { mutableStateOf(false) }
    var showOriginal by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val loadImagesPref = repo.prefs.loadImages.flow.collectAsState().value
    val autoTranslate = repo.prefs.autoTranslate.flow.collectAsState().value
    val target = repo.prefs.translateTarget.flow.collectAsState().value
    val vips = repo.vips.collectAsState(initial = emptyList()).value

    LaunchedEffect(id) {
        loading = true
        try {
            val m = repo.loadBody(id)
            msg = m
            if (m != null && !m.seen) repo.setSeen(m, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = friendly(e)
        }
        loading = false
    }

    val m = msg
    val plain = if (m == null) "" else {
        val t = m.bodyText ?: ""
        if (t.isNotBlank()) t else htmlToText(m.bodyHtml)
    }

    fun translate(manual: Boolean) {
        scope.launch {
            trBusy = true
            try {
                val lang = TranslationService.detect(plain)
                if (lang == null) {
                    if (manual) trInfo = "Sprache nicht erkannt."
                } else if (lang == target) {
                    if (manual) trInfo = "Die Nachricht ist bereits auf " + langName(target) + "."
                } else {
                    translated = TranslationService.translate(plain, lang, target)
                    trInfo = "Übersetzt aus " + langName(lang) + " nach " + langName(target)
                    showOriginal = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                trInfo = "Übersetzung fehlgeschlagen: " + friendly(e)
            } finally {
                trBusy = false
            }
        }
    }

    LaunchedEffect(m?.id, autoTranslate) {
        if (autoTranslate && m != null && plain.isNotBlank() && translated == null) translate(false)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
                actions = {
                    if (m != null) {
                        IconButton(onClick = { nav.navigate("compose?mode=reply&msgId=" + m.id) }) {
                            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = "Antworten")
                        }
                        IconButton(onClick = {
                            repo.delete(m)
                            nav.popBackStack()
                        }) { Icon(Icons.Filled.Delete, contentDescription = "Löschen") }
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Mehr")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Allen antworten") }, onClick = {
                                menu = false
                                nav.navigate("compose?mode=replyall&msgId=" + m.id)
                            })
                            DropdownMenuItem(text = { Text("Weiterleiten") }, onClick = {
                                menu = false
                                nav.navigate("compose?mode=forward&msgId=" + m.id)
                            })
                            DropdownMenuItem(text = { Text("Als ungelesen markieren") }, onClick = {
                                menu = false
                                repo.setSeen(m, false)
                                nav.popBackStack()
                            })
                            DropdownMenuItem(
                                text = { Text(if (m.flagged) "Markierung entfernen" else "Mit Stern markieren") },
                                onClick = {
                                    menu = false
                                    repo.toggleFlag(m)
                                    msg = m.copy(flagged = !m.flagged)
                                }
                            )
                            val isVip = vips.any { it.address == m.fromAddr.lowercase() }
                            DropdownMenuItem(
                                text = { Text(if (isVip) "Aus „Wichtige Absender“ entfernen" else "Zu „Wichtige Absender“ hinzufügen") },
                                onClick = {
                                    menu = false
                                    scope.launch { repo.toggleVip(m.fromAddr) }
                                }
                            )
                            DropdownMenuItem(text = { Text("Übersetzen") }, onClick = {
                                menu = false
                                translate(true)
                            })
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (loading || trBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val err = error
            if (err != null) {
                Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            if (m != null) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(m.subject.ifBlank { "(kein Betreff)" }, style = MaterialTheme.typography.titleMedium)
                    val who = if (m.fromName.isNotBlank()) m.fromName + " <" + m.fromAddr + ">" else m.fromAddr
                    Text(who, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "An: " + m.toText + " · " + fullDate(m.date),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val atts = AttachmentJson.decode(m.attachmentsJson)
                if (atts.isNotEmpty()) {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        for (att in atts) {
                            AssistChip(
                                onClick = {
                                    scope.launch {
                                        try {
                                            val f = repo.attachmentFile(m, att)
                                            openFile(ctx, f, att)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            Toast.makeText(ctx, friendly(e), Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                label = { Text(att.name + sizeText(att)) },
                                leadingIcon = { Icon(Icons.Filled.AttachFile, contentDescription = null) }
                            )
                        }
                    }
                }
                val info = trInfo
                if (info != null) {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(info, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                        if (translated != null) {
                            TextButton(onClick = { showOriginal = !showOriginal }) {
                                Text(if (showOriginal) "Übersetzung" else "Original")
                            }
                        }
                    }
                }
                val html = m.bodyHtml
                val tr = translated
                val remoteOk = loadImagesPref || imagesNow
                if (html != null && !remoteOk && html.contains("<img", ignoreCase = true) && (tr == null || showOriginal)) {
                    Row(Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            "Externe Inhalte sind blockiert.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        TextButton(onClick = { imagesNow = true }) { Text("Bilder laden") }
                    }
                }
                if (tr != null && !showOriginal) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        SelectionContainer { Text(tr) }
                    }
                } else if (!html.isNullOrBlank()) {
                    HtmlView(html, remoteOk, Modifier.weight(1f).fillMaxWidth())
                } else {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        SelectionContainer { Text(plain.ifBlank { "(kein Text)" }) }
                    }
                }
            }
        }
    }
}

private fun sizeText(a: AttachmentInfo): String {
    if (a.size <= 0) return ""
    val kb = a.size / 1024.0
    return if (kb < 1024) " (" + Math.round(kb) + " KB)" else " (" + String.format("%.1f", kb / 1024.0) + " MB)"
}

private fun openFile(ctx: android.content.Context, f: java.io.File, att: AttachmentInfo) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    var mime = att.mime
    if (mime.isBlank() || mime == "application/octet-stream") {
        val ext = att.name.substringAfterLast('.', "").lowercase()
        mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
    val i = Intent(Intent.ACTION_VIEW)
    i.setDataAndType(uri, mime)
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        ctx.startActivity(i)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "Keine App zum Öffnen dieses Anhangs gefunden.", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun HtmlView(html: String, allowRemote: Boolean, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val scheme = request.url.scheme ?: ""
                        if (scheme == "http" || scheme == "https" || scheme == "mailto" || scheme == "tel") {
                            try {
                                c.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (e: Exception) {
                                // kein passender Handler
                            }
                        }
                        return true
                    }
                }
            }
        },
        update = { wv ->
            wv.settings.blockNetworkLoads = !allowRemote
            wv.settings.blockNetworkImage = !allowRemote
            val stamp = html.hashCode().toString() + "|" + allowRemote
            if (wv.tag != stamp) {
                wv.tag = stamp
                wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() }
    )
}
