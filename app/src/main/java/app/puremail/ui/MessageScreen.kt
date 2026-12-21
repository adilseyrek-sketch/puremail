@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import app.puremail.R
import app.puremail.T
import app.puremail.folderLabel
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
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
    var translatedHtml by remember { mutableStateOf<String?>(null) }
    var trInfo by remember { mutableStateOf<String?>(null) }
    var trBusy by remember { mutableStateOf(false) }
    var showOriginal by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // Ordnerrolle der Mail (für „Kein Spam“)
    var folderRole by remember { mutableStateOf<String?>(null) }

    val loadImagesPref = repo.prefs.loadImages.flow.collectAsState().value
    val autoTranslate = repo.prefs.autoTranslate.flow.collectAsState().value
    val target = repo.prefs.translateTarget.flow.collectAsState().value
    val excluded = repo.prefs.translateExclude.flow.collectAsState().value
    val darkMail = repo.prefs.darkMail.flow.collectAsState().value
    val appDark = isAppDark(repo)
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
        val mm = msg ?: return
        scope.launch {
            trBusy = true
            try {
                val lang = TranslationService.detect(plain)
                val excludedSet = excluded.split(',').filter { it.isNotBlank() }.toSet()
                if (lang == null) {
                    if (manual) trInfo = T.s(R.string.lang_unknown)
                } else if (lang == target) {
                    if (manual) trInfo = T.s(R.string.msg_already_in, langName(target))
                } else if (!manual && excludedSet.contains(lang)) {
                    // Sprache ist in den Einstellungen von der automatischen Übersetzung ausgenommen
                } else {
                    val html = mm.bodyHtml
                    if (!html.isNullOrBlank()) {
                        // HTML-Mail: nur die Textstellen übersetzen, Layout und Bilder bleiben erhalten
                        translatedHtml = TranslationService.translateHtml(html, lang, target)
                        translated = null
                    } else {
                        translated = TranslationService.translate(plain, lang, target)
                        translatedHtml = null
                    }
                    trInfo = T.s(R.string.translated_from_to, langName(lang), langName(target))
                    showOriginal = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                trInfo = T.s(R.string.translation_failed, friendly(e))
            } finally {
                trBusy = false
            }
        }
    }

    LaunchedEffect(m?.id, autoTranslate) {
        if (autoTranslate && m != null && plain.isNotBlank() && translated == null && translatedHtml == null) translate(false)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = T.s(R.string.back))
                    }
                },
                actions = {
                    if (m != null) {
                        LaunchedEffect(m.id) {
                            folderRole = try {
                                repo.db.folders().forAccountNow(m.accountId).firstOrNull { it.path == m.folder }?.role
                            } catch (e: Exception) {
                                null
                            }
                        }
                        if (folderRole == "SPAM") {
                            IconButton(onClick = {
                                repo.moveToInbox(listOf(m))
                                nav.popBackStack()
                            }) { Icon(Icons.Filled.MoveToInbox, contentDescription = T.s(R.string.not_spam)) }
                        }
                        IconButton(onClick = { nav.navigate("compose?mode=reply&msgId=" + m.id) }) {
                            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = T.s(R.string.reply))
                        }
                        IconButton(onClick = {
                            repo.delete(m)
                            nav.popBackStack()
                        }) { Icon(Icons.Filled.Delete, contentDescription = T.s(R.string.delete)) }
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = T.s(R.string.more))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(T.s(R.string.reply_all)) }, onClick = {
                                menu = false
                                nav.navigate("compose?mode=replyall&msgId=" + m.id)
                            })
                            DropdownMenuItem(text = { Text(T.s(R.string.forward)) }, onClick = {
                                menu = false
                                nav.navigate("compose?mode=forward&msgId=" + m.id)
                            })
                            DropdownMenuItem(text = { Text(T.s(R.string.mark_unread)) }, onClick = {
                                menu = false
                                repo.setSeen(m, false)
                                nav.popBackStack()
                            })
                            DropdownMenuItem(
                                text = { Text(if (m.flagged) T.s(R.string.unstar) else T.s(R.string.star)) },
                                onClick = {
                                    menu = false
                                    repo.toggleFlag(m)
                                    msg = m.copy(flagged = !m.flagged)
                                }
                            )
                            val isVip = vips.any { it.address == m.fromAddr.lowercase() }
                            DropdownMenuItem(
                                text = { Text(if (isVip) T.s(R.string.vip_remove) else T.s(R.string.vip_add)) },
                                onClick = {
                                    menu = false
                                    scope.launch { repo.toggleVip(m.fromAddr) }
                                }
                            )
                            DropdownMenuItem(text = { Text(T.s(R.string.translate)) }, onClick = {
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
                Text(
                    m.subject.ifBlank { T.s(R.string.no_subject) },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
                )
                Row(
                    Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    SenderAvatar(m.fromName, m.fromAddr, 44.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(
                            m.fromName.ifBlank { m.fromAddr },
                            style = MaterialTheme.typography.titleSmall
                        )
                        if (m.fromName.isNotBlank()) {
                            Text(
                                m.fromAddr,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            T.s(R.string.to_line, m.toText, fullDate(m.date)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                val hasTranslation = translated != null || translatedHtml != null
                if (info != null) {
                    Text(
                        info,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                if (hasTranslation) {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !showOriginal, onClick = { showOriginal = false }, label = { Text(T.s(R.string.translation)) })
                        FilterChip(selected = showOriginal, onClick = { showOriginal = true }, label = { Text(T.s(R.string.original)) })
                    }
                }
                val html = m.bodyHtml
                val tr = translated
                val trHtml = translatedHtml
                val showTr = hasTranslation && !showOriginal
                val remoteOk = loadImagesPref || imagesNow
                val darken = appDark && darkMail
                if (html != null && !remoteOk && html.contains("<img", ignoreCase = true)) {
                    Row(Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            T.s(R.string.remote_blocked),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        TextButton(onClick = { imagesNow = true }) { Text(T.s(R.string.load_images)) }
                    }
                }
                if (showTr && trHtml != null) {
                    HtmlView(trHtml, remoteOk, darken, Modifier.weight(1f).fillMaxWidth())
                } else if (showTr && tr != null) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        SelectionContainer { Text(tr) }
                    }
                } else if (!html.isNullOrBlank()) {
                    HtmlView(html, remoteOk, darken, Modifier.weight(1f).fillMaxWidth())
                } else {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        SelectionContainer { Text(plain.ifBlank { T.s(R.string.no_text) }) }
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
        Toast.makeText(ctx, T.s(R.string.no_app_for_attachment), Toast.LENGTH_LONG).show()
    }
}

@Composable
internal fun HtmlView(html: String, allowRemote: Boolean, darken: Boolean, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { c ->
            // Immer helles Farbschema melden; das Abdunkeln übernimmt DARK_CSS (sonst doppelte Umkehrung)
            WebView(android.view.ContextThemeWrapper(c, android.R.style.Theme_Material_Light)).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: android.view.View) {}
                    override fun onViewDetachedFromWindow(v: android.view.View) {
                        if (v.tag === RELEASED) v.post { (v as WebView).destroy() }
                    }
                })
                webViewClient = object : WebViewClient() {
                    // Absturz des Anzeigeprozesses darf nicht die ganze App beenden
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        (view.parent as? android.view.ViewGroup)?.removeView(view)
                        view.destroy()
                        return true
                    }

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
            val stamp = html.hashCode().toString() + "|" + allowRemote + "|" + darken
            if (wv.tag !== RELEASED && wv.tag != stamp) {
                wv.tag = stamp
                wv.setBackgroundColor(if (darken) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                wv.loadDataWithBaseURL(null, if (darken) darkenHtml(html) else html, "text/html", "utf-8", null)
            }
        },
        // Erst zerstören, wenn die WebView wirklich vom Fenster gelöst ist. Ein destroy() während der
        // Zurück-Animation (noch angehängt) konnte das Zeichnen des ganzen Fensters stoppen: grauer Bildschirm.
        onRelease = { wv ->
            wv.tag = RELEASED
            wv.stopLoading()
            if (!wv.isAttachedToWindow) wv.destroy()
        }
    )
}

/**
 * Dunkle Darstellung von HTML-Mails: Farben werden invertiert und der Farbton zurückgedreht,
 * Bilder werden doppelt invertiert und behalten damit ihre Originalfarben.
 */
// Der Filter sitzt auf <body> mit eigenem hellem Grund. Auf <html> wirkte er nicht auf den Seitenhintergrund:
// Mails ohne eigene Hintergrundfarbe zeigten hellen Text auf Weiß (unlesbar).
private const val DARK_CSS =
    "<style>html{background:#0f0f0f!important;min-height:100%}" +
        "body{background:#f0f0f0!important;min-height:100vh;margin:0;padding:8px;box-sizing:border-box;" +
        "filter:invert(1) hue-rotate(180deg)!important}" +
        "img,picture,video,[style*=\"background-image\"]{filter:invert(1) hue-rotate(180deg)!important}</style>"

private fun darkenHtml(html: String): String {
    val i = html.indexOf("</head>", ignoreCase = true)
    return if (i >= 0) html.substring(0, i) + DARK_CSS + html.substring(i) else DARK_CSS + html
}

private val RELEASED = Any()
