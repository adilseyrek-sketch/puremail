package app.puremail.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import app.puremail.ACCOUNT_COLORS
import app.puremail.R
import app.puremail.T
import app.puremail.mail.AttachmentInfo
import app.puremail.mail.AttachmentJson
import app.puremail.mail.MailClient
import app.puremail.mail.MicrosoftOAuth
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import app.puremail.mail.ServerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.mail.internet.InternetAddress

data class Suggestion(val address: String, val name: String?)

class Draft(
    val to: String,
    val cc: String,
    val bcc: String,
    val subject: String,
    val body: String,
    val inReplyTo: String?,
    val references: String?,
    val attachments: List<Uri>,
    val html: String? = null
)

class MailRepository(private val ctx: Context) {

    val db: AppDb = AppDb.build(ctx)
    val prefs = Prefs(ctx)
    private val creds by lazy { CredentialStore(ctx) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val io = Dispatchers.IO

    val accountsState: StateFlow<List<Account>?> =
        db.accounts().all().map<List<Account>, List<Account>?> { it }
            .stateIn(scope, SharingStarted.Eagerly, null)
    val allFolders: Flow<List<FolderEntity>> = db.folders().all()
    val unread: Flow<List<UnreadRow>> = db.messages().unreadRows()
    val vips: Flow<List<Vip>> = db.vips().all()

    // ------------------------------------------------------------ Konten

    suspend fun addAccount(
        email: String,
        displayName: String,
        password: String,
        cfg: ServerConfig,
        username: String?
    ): Long {
        val existing = db.accounts().allNow()
        if (existing.any { it.email.equals(email, ignoreCase = true) }) {
            throw IllegalStateException(T.s(R.string.err_account_exists))
        }
        val user = if (!username.isNullOrBlank()) {
            username
        } else if (cfg.usernameIsEmail) {
            email
        } else {
            email.substringBefore('@')
        }
        val acc = Account(
            email = email,
            displayName = displayName.trim(),
            username = user,
            imapHost = cfg.imapHost,
            imapPort = cfg.imapPort,
            imapSecurity = cfg.imapSecurity,
            smtpHost = cfg.smtpHost,
            smtpPort = cfg.smtpPort,
            smtpSecurity = cfg.smtpSecurity,
            appendSent = cfg.appendSent,
            color = ACCOUNT_COLORS[existing.size % ACCOUNT_COLORS.size]
        )
        withContext(io) {
            MailClient.testImap(acc, password)
            MailClient.testSmtp(acc, password)
        }
        val id = db.accounts().insert(acc)
        creds.set(id, password)
        try {
            refreshFolders(id)
        } catch (e: Exception) {
            // Ordnerliste wird beim ersten Abruf erneut versucht
        }
        return id
    }

    /** Konto mit Microsoft-Anmeldung (OAuth) anlegen. Server: outlook.office365.com / smtp-mail.outlook.com. */
    suspend fun addOAuthAccount(email: String, displayName: String, tokens: MicrosoftOAuth.Tokens): Long {
        val existing = db.accounts().allNow()
        if (existing.any { it.email.equals(email, ignoreCase = true) }) {
            throw IllegalStateException(T.s(R.string.err_account_exists))
        }
        val acc = Account(
            email = email,
            displayName = displayName.trim(),
            username = email,
            imapHost = "outlook.office365.com",
            imapPort = 993,
            imapSecurity = "SSL",
            smtpHost = "smtp-mail.outlook.com",
            smtpPort = 587,
            smtpSecurity = "STARTTLS",
            appendSent = false,
            color = ACCOUNT_COLORS[existing.size % ACCOUNT_COLORS.size],
            authType = "OAUTH_MS"
        )
        withContext(io) {
            MailClient.testImap(acc, tokens.access)
            MailClient.testSmtp(acc, tokens.access)
        }
        val id = db.accounts().insert(acc)
        storeTokens(id, tokens)
        try {
            refreshFolders(id)
        } catch (e: Exception) {
            // Ordnerliste wird beim ersten Abruf erneut versucht
        }
        return id
    }

    private val tokenLock = Mutex()

    private fun storeTokens(id: Long, t: MicrosoftOAuth.Tokens) {
        val o = JSONObject()
        o.put("a", t.access)
        o.put("r", t.refresh)
        o.put("e", t.expiresAt)
        creds.setOAuth(id, o.toString())
    }

    /** Passwort bzw. gültiges Microsoft-Zugriffstoken (wird bei Bedarf erneuert). */
    suspend fun secretFor(a: Account): String = secret(a)

    private suspend fun secret(a: Account): String {
        if (a.authType != "OAUTH_MS") return creds.get(a.id)
        return tokenLock.withLock {
            val raw = creds.getOAuth(a.id) ?: throw IOException(T.s(R.string.err_ms_missing))
            val o = JSONObject(raw)
            val access = o.optString("a")
            val expires = o.optLong("e", 0L)
            if (access.isNotEmpty() && expires - 120_000L > System.currentTimeMillis()) {
                access
            } else {
                val t = MicrosoftOAuth.refresh(o.optString("r"))
                storeTokens(a.id, t)
                t.access
            }
        }
    }

    /** Signatur für ein Konto, mit Trennzeile "-- " nach Mail-Konvention; leer, wenn keine. */
    fun signatureBlock(accountId: Long): String {
        val text = when (prefs.signatureMode.flow.value) {
            "master" -> prefs.masterSignature.flow.value
            "account" -> prefs.accountSignature(accountId).flow.value
            else -> ""
        }.trimEnd()
        return if (text.isBlank()) "" else "\n\n-- \n" + text
    }

    /** Absendername eines Kontos ändern (erscheint beim Empfänger als „Name <adresse>“). */
    suspend fun setDisplayName(id: Long, name: String) {
        val a = db.accounts().get(id) ?: return
        db.accounts().update(a.copy(displayName = name.trim()))
    }

    /** Push für ein Konto ein-/ausschalten und den Push-Dienst anpassen. */
    suspend fun setPush(id: Long, on: Boolean) {
        db.accounts().setPush(id, on)
        app.puremail.PushService.update(ctx)
    }

    suspend fun removeAccount(id: Long) {
        withContext(io) { MailClient.disconnect(id) }
        db.accounts().setPush(id, false)
        app.puremail.PushService.update(ctx)
        db.messages().deleteForAccount(id)
        db.folders().deleteForAccount(id)
        db.accounts().delete(id)
        creds.remove(id)
    }

    suspend fun refreshFolders(accountId: Long) {
        val a = db.accounts().get(accountId) ?: return
        val list = withContext(io) { MailClient.listFolders(a, secret(a)) }
        db.withTransaction {
            db.folders().deleteForAccount(accountId)
            db.folders().insertAll(list)
        }
    }

    // ------------------------------------------------------------ Synchronisation

    /** Liefert die neu hinzugekommenen ungelesenen Nachrichten (leer beim allerersten Abruf eines Ordners). */
    suspend fun syncFolder(accountId: Long, path: String, window: Int): List<MessageEntity> {
        val a = db.accounts().get(accountId) ?: return emptyList()
        val pw = secret(a)
        val known = db.messages().uids(a.id, path).toSet()
        val r = withContext(io) { MailClient.fetchWindow(a, pw, path, window, known) }
        db.withTransaction {
            db.messages().insertAll(r.fresh)
            for ((uid, st) in r.state) {
                if (known.contains(uid)) {
                    db.messages().updateFlags(a.id, path, uid, st.first, st.second)
                }
            }
            for ((uid, st) in r.olderState) {
                db.messages().updateFlags(a.id, path, uid, st.first, st.second)
            }
            // nicht mehr auf dem Server: im Fenster fehlend, oder (nach dem Abgleich) auch ältere
            val removed = known.filter {
                !r.state.containsKey(it) && !r.olderState.containsKey(it) && (it >= r.minUid || r.olderChecked)
            }
            for (chunk in removed.chunked(500)) {
                db.messages().deleteUids(a.id, path, chunk)
            }
        }
        return if (known.isEmpty()) emptyList() else r.fresh.filter { !it.seen }
    }

    // ------------------------------------------------------------ Lesen

    private val prefetching = HashSet<String>()

    /** Lädt die Texte der neuesten Nachrichten eines Ordners vorab, damit sie sofort aufgehen. */
    fun prefetchBodies(accountId: Long, path: String, limit: Int = 20) {
        val key = "$accountId|$path"
        synchronized(prefetching) { if (!prefetching.add(key)) return }
        scope.launch {
            try {
                for (id in db.messages().withoutBody(accountId, path, limit)) {
                    try {
                        loadBody(id)
                    } catch (e: Exception) {
                        // einzelne Nachricht überspringen; wird beim Öffnen erneut versucht
                    }
                }
            } finally {
                synchronized(prefetching) { prefetching.remove(key) }
            }
        }
    }

    suspend fun loadBody(id: Long): MessageEntity? {
        val m = db.messages().get(id) ?: return null
        if (m.bodyText != null) return m
        val a = db.accounts().get(m.accountId) ?: return m
        val pw = secret(a)
        val r = withContext(io) { MailClient.fetchBody(a, pw, m.folder, m.uid) }
        db.messages().setBody(
            id,
            r.text.take(MAX_TEXT),
            r.html?.let { limitHtml(it) },
            AttachmentJson.encode(r.attachments),
            r.attachments.isNotEmpty(),
            r.messageId,
            r.references
        )
        return db.messages().get(id)
    }

    /**
     * Android liest eine Datenbankzeile nur bis etwa 2 MB; größere Mails ließen sich nicht mehr öffnen
     * und belegten viel Speicher. Fast immer stammt die Größe von direkt eingebetteten Bildern
     * (data:-Adressen); die werden bei sehr großen Mails entfernt, erst danach wird notfalls gekürzt.
     */
    private fun limitHtml(html: String): String {
        if (html.length <= 400_000) return html
        val stripped = DATA_URI.replace(html) { mr -> mr.groupValues[1] + "=" + mr.groupValues[2] + mr.groupValues[2] }
            .replace(CSS_DATA_URI, "url()")
        return stripped.take(MAX_HTML)
    }

    fun setSeen(m: MessageEntity, seen: Boolean) {
        scope.launch {
            db.messages().setSeen(m.id, seen)
            serverFlags(m, seen, null)
        }
    }

    fun toggleFlag(m: MessageEntity) {
        scope.launch {
            db.messages().setFlagged(m.id, !m.flagged)
            serverFlags(m, null, !m.flagged)
        }
    }

    private suspend fun serverFlags(m: MessageEntity, seen: Boolean?, flagged: Boolean?) {
        try {
            val a = db.accounts().get(m.accountId) ?: return
            MailClient.setFlags(a, secret(a), m.folder, m.uid, seen, flagged)
        } catch (e: Exception) {
            // wird beim nächsten Abruf mit dem Server abgeglichen
        }
    }

    fun delete(m: MessageEntity) {
        scope.launch {
            db.messages().delete(m.id)
            try {
                val a = db.accounts().get(m.accountId) ?: return@launch
                val trash = db.folders().forAccountNow(a.id).firstOrNull { it.role == "TRASH" }?.path
                MailClient.delete(a, secret(a), m.folder, m.uid, trash)
            } catch (e: Exception) {
                // Nachricht erscheint beim nächsten Abruf wieder, falls der Server das Löschen abgelehnt hat
            }
        }
    }

    // ------------------------------------------------------------ Mehrfachauswahl

    fun deleteMany(list: List<MessageEntity>) {
        scope.launch {
            for (m in list) db.messages().delete(m.id)
            for ((key, group) in list.groupBy { Pair(it.accountId, it.folder) }) {
                try {
                    val a = db.accounts().get(key.first) ?: continue
                    val trash = db.folders().forAccountNow(a.id).firstOrNull { it.role == "TRASH" }?.path
                    MailClient.deleteMany(a, secret(a), key.second, group.map { it.uid }, trash)
                } catch (e: Exception) {
                    // abgelehnte Nachrichten erscheinen beim nächsten Abruf wieder
                }
            }
        }
    }

    /**
     * Suche auf dem Server; Treffer, die noch nicht auf dem Gerät sind, werden gespeichert.
     * accountId null: Posteingänge aller Konten. Liefert die IDs aller Treffer.
     */
    suspend fun searchServer(accountId: Long?, folder: String, q: String): List<Long> {
        val accs = if (accountId == null) db.accounts().allNow() else listOfNotNull(db.accounts().get(accountId))
        val ids = ArrayList<Long>()
        var firstError: Exception? = null
        var anyOk = false
        for (a in accs) {
            try {
                val pw = secret(a)
                val found = withContext(io) { MailClient.search(a, pw, folder, q) }
                db.messages().insertAll(found)
                for (m in found) db.messages().idFor(a.id, folder, m.uid)?.let { ids.add(it) }
                anyOk = true
            } catch (e: Exception) {
                if (firstError == null) firstError = e
            }
        }
        val err = firstError
        if (!anyOk && err != null) throw err
        return ids
    }

    /** Suche auf dem Gerät über Betreff, Absender, Empfänger und gespeicherte Mailtexte. */
    suspend fun searchLocal(accountId: Long?, folder: String, q: String): List<Long> {
        val esc = q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        if (esc.isEmpty()) return emptyList()
        return db.messages().searchIds(accountId, folder, "%" + esc + "%")
    }

    /** „Kein Spam“: Nachrichten in den Posteingang ihres Kontos verschieben. */
    fun moveToInbox(list: List<MessageEntity>) {
        scope.launch {
            for (m in list) db.messages().delete(m.id)
            for ((key, group) in list.groupBy { Pair(it.accountId, it.folder) }) {
                try {
                    val a = db.accounts().get(key.first) ?: continue
                    val inbox = db.folders().forAccountNow(a.id).firstOrNull { it.role == "INBOX" }?.path ?: "INBOX"
                    MailClient.moveMany(a, secret(a), key.second, group.map { it.uid }, inbox)
                    // verschobene Mails gleich im Posteingang anzeigen
                    syncFolder(a.id, inbox, 100)
                } catch (e: Exception) {
                    // abgelehnte Nachrichten erscheinen beim nächsten Abruf wieder im Spam-Ordner
                }
            }
        }
    }

    fun setSeenMany(list: List<MessageEntity>, seen: Boolean) {
        scope.launch {
            for (m in list) db.messages().setSeen(m.id, seen)
            for ((key, group) in list.groupBy { Pair(it.accountId, it.folder) }) {
                try {
                    val a = db.accounts().get(key.first) ?: continue
                    MailClient.setFlagMany(a, secret(a), key.second, group.map { it.uid }, javax.mail.Flags.Flag.SEEN, seen)
                } catch (e: Exception) {
                }
            }
        }
    }

    fun setFlaggedMany(list: List<MessageEntity>, flagged: Boolean) {
        scope.launch {
            for (m in list) db.messages().setFlagged(m.id, flagged)
            for ((key, group) in list.groupBy { Pair(it.accountId, it.folder) }) {
                try {
                    val a = db.accounts().get(key.first) ?: continue
                    MailClient.setFlagMany(a, secret(a), key.second, group.map { it.uid }, javax.mail.Flags.Flag.FLAGGED, flagged)
                } catch (e: Exception) {
                }
            }
        }
    }

    /** Absender in die eigene Liste wichtiger Absender aufnehmen bzw. daraus entfernen. */
    suspend fun toggleVip(address: String) {
        val key = address.lowercase()
        if (db.vips().count(key) > 0) db.vips().remove(key) else db.vips().add(Vip(key))
    }

    // ------------------------------------------------------------ Anhänge

    suspend fun attachmentFile(m: MessageEntity, att: AttachmentInfo): File = withContext(io) {
        val dir = File(ctx.cacheDir, "attachments")
        dir.mkdirs()
        val safe = att.name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
        val f = File(dir, m.id.toString() + "_" + att.path.replace('/', '-') + "_" + safe)
        if (!f.exists() || f.length() == 0L) {
            val a = db.accounts().get(m.accountId) ?: throw IllegalStateException(T.s(R.string.err_account_not_found))
            MailClient.downloadAttachment(a, secret(a), m.folder, m.uid, att.path, f)
        }
        f
    }

    // ------------------------------------------------------------ Senden

    suspend fun send(accountId: Long, d: Draft) {
        withContext(io) {
            val a = db.accounts().get(accountId) ?: throw IllegalStateException(T.s(R.string.err_account_not_found))
            val pw = secret(a)
            val atts = d.attachments.map { readAttachment(it) }
            val refs = listOfNotNull(d.references, d.inReplyTo).joinToString(" ").ifBlank { null }
            val mail = MailClient.OutgoingMail(d.to, d.cc, d.bcc, d.subject, d.body, d.inReplyTo, refs, atts, d.html)
            val msg = MailClient.send(a, pw, mail)
            recordAddresses(listOf(d.to, d.cc, d.bcc))
            if (a.appendSent) {
                val sent = db.folders().forAccountNow(a.id).firstOrNull { it.role == "SENT" }
                if (sent != null) {
                    try {
                        MailClient.appendToSent(a, pw, sent.path, msg)
                    } catch (e: Exception) {
                        // Versand war erfolgreich; Kopie im Ordner "Gesendet" ist nicht kritisch
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ Entwürfe

    /** Ort eines gespeicherten Entwurfs auf dem Server. */
    data class DraftRef(val accountId: Long, val path: String, val uid: Long)

    private suspend fun draftsPath(accountId: Long): String =
        db.folders().forAccountNow(accountId).firstOrNull { it.role == "DRAFTS" }?.path ?: "Drafts"

    /**
     * Entwurf im Entwürfe-Ordner speichern. [previous]: frühere Fassungen (auch in einem anderen Konto,
     * falls der Absender gewechselt wurde), die danach gelöscht werden. Liefert den Ort der neuen Fassung.
     */
    suspend fun saveDraft(accountId: Long, d: Draft, key: String, previous: List<DraftRef>): DraftRef? = withContext(io) {
        val a = db.accounts().get(accountId) ?: throw IllegalStateException(T.s(R.string.err_account_not_found))
        val pw = secret(a)
        val atts = d.attachments.map { readAttachment(it) }
        val refs = listOfNotNull(d.references, d.inReplyTo).joinToString(" ").ifBlank { null }
        val mail = MailClient.OutgoingMail(d.to, d.cc, d.bcc, d.subject, d.body, d.inReplyTo, refs, atts, d.html)
        val path = draftsPath(a.id)
        val uid = MailClient.saveDraft(a, pw, path, mail, key)
        val newRef = if (uid > 0) DraftRef(a.id, path, uid) else null
        deleteDraftRefs(previous.filter { it != newRef }, null)
        try {
            syncFolder(a.id, path, 100)
        } catch (e: Exception) {
        }
        newRef
    }

    /** Nach dem Senden: gespeicherte Fassungen im Hintergrund löschen (läuft weiter, wenn der Editor schließt). */
    fun discardDraftLater(refs: List<DraftRef>, key: String?, keyAccountId: Long?) {
        scope.launch { deleteDraftRefs(refs, key, keyAccountId) }
    }

    /** Gespeicherte Fassungen eines Entwurfs löschen (z. B. nach dem Senden). Fehler werden übergangen. */
    suspend fun deleteDraftRefs(refs: List<DraftRef>, key: String?, keyAccountId: Long? = null) = withContext(io) {
        val groups = refs.groupBy { Pair(it.accountId, it.path) }.toMutableMap()
        if (key != null && keyAccountId != null) {
            val p = draftsPath(keyAccountId)
            if (!groups.containsKey(Pair(keyAccountId, p))) groups[Pair(keyAccountId, p)] = emptyList()
        }
        for ((k, list) in groups) {
            try {
                val a = db.accounts().get(k.first) ?: continue
                for (r in list) {
                    db.messages().idFor(a.id, r.path, r.uid)?.let { db.messages().delete(it) }
                }
                MailClient.deleteDrafts(a, secret(a), k.second, if (k.first == keyAccountId) key else null, list.map { it.uid })
                if (k.first == keyAccountId) syncFolder(a.id, k.second, 100)
            } catch (e: Exception) {
            }
        }
    }

    /** Gespeicherten Entwurf zum Weiterschreiben laden: Kopf, Inhalt und Anhänge (als teilbare Dateien). */
    class LoadedDraft(
        val message: MessageEntity,
        val headers: MailClient.DraftHeaders?,
        val attachments: List<Uri>
    )

    suspend fun loadDraft(msgId: Long): LoadedDraft? {
        val m = loadBody(msgId) ?: return null
        val a = db.accounts().get(m.accountId) ?: return null
        val pw = secret(a)
        val headers = withContext(io) {
            try {
                MailClient.draftHeaders(a, pw, m.folder, m.uid)
            } catch (e: Exception) {
                null
            }
        }
        val uris = ArrayList<Uri>()
        for (att in AttachmentJson.decode(m.attachmentsJson)) {
            try {
                val f = attachmentFile(m, att)
                uris.add(androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f))
            } catch (e: Exception) {
            }
        }
        return LoadedDraft(m, headers, uris)
    }

    private fun readAttachment(uri: Uri): MailClient.OutAttachment {
        var name = T.s(R.string.attachment)
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) name = c.getString(i) ?: name
            }
        }
        val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException(T.s(R.string.err_attachment_read, name))
        return MailClient.OutAttachment(name, mime, bytes)
    }

    private suspend fun recordAddresses(fields: List<String>) {
        val now = System.currentTimeMillis()
        for (f in fields) {
            if (f.isBlank()) continue
            val parsed = try {
                InternetAddress.parse(f.replace(';', ','), false)
            } catch (e: Exception) {
                continue
            }
            for (ia in parsed) {
                val addr = ia.address?.lowercase() ?: continue
                val old = db.addresses().get(addr)
                db.addresses().upsert(
                    AddressEntity(addr, ia.personal ?: old?.name, (old?.useCount ?: 0) + 1, now)
                )
            }
        }
    }

    // ------------------------------------------------------------ Adressvorschläge

    /** Bereits verwendete Adressen, Absender empfangener Mails und (mit Berechtigung) Handy-Kontakte. */
    suspend fun suggest(query: String): List<Suggestion> = withContext(io) {
        val q = query.trim()
        val out = LinkedHashMap<String, Suggestion>()
        for (e in db.addresses().search(q)) out.putIfAbsent(e.address.lowercase(), Suggestion(e.address, e.name))
        for (c in contactSuggestions(q)) out.putIfAbsent(c.address.lowercase(), c)
        for (s in db.addresses().searchSenders(q)) {
            if (s.address.isNotBlank()) out.putIfAbsent(s.address.lowercase(), Suggestion(s.address, s.name))
        }
        out.values.take(8)
    }

    fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun contactSuggestions(q: String): List<Suggestion> {
        if (!hasContactsPermission()) return emptyList()
        val out = ArrayList<Suggestion>()
        val like = "%$q%"
        try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Email.ADDRESS,
                    ContactsContract.Contacts.DISPLAY_NAME
                ),
                ContactsContract.CommonDataKinds.Email.ADDRESS + " LIKE ? OR " +
                    ContactsContract.Contacts.DISPLAY_NAME + " LIKE ?",
                arrayOf(like, like),
                ContactsContract.Contacts.DISPLAY_NAME + " ASC"
            )?.use { c ->
                while (c.moveToNext() && out.size < 20) {
                    val addr = c.getString(0) ?: continue
                    out.add(Suggestion(addr, c.getString(1)))
                }
            }
        } catch (e: Exception) {
            // Kontakte nicht lesbar: nur Verlaufsadressen anbieten
        }
        return out
    }
}

private const val MAX_TEXT = 300_000
private const val MAX_HTML = 900_000
private val DATA_URI = Regex("""(src|href)\s*=\s*(["'])data:[^"']{2000,}\2""", RegexOption.IGNORE_CASE)
private val CSS_DATA_URI = Regex("""url\(\s*["']?data:[^)]{2000,}\)""", RegexOption.IGNORE_CASE)
