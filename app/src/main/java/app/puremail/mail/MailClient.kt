package app.puremail.mail

import app.puremail.R
import app.puremail.T
import app.puremail.data.Account
import app.puremail.data.FolderEntity
import app.puremail.data.MessageEntity
import com.sun.mail.imap.IMAPFolder
import java.io.File
import java.nio.charset.Charset
import java.util.Date
import java.util.Properties
import java.util.UUID
import javax.activation.DataHandler
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.Store
import javax.mail.UIDFolder
import javax.mail.internet.ContentType
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.internet.MimePart
import javax.mail.internet.MimeUtility
import javax.mail.util.ByteArrayDataSource

/** Synchroner IMAP/SMTP-Zugriff. Aufrufe immer von einem Hintergrund-Thread aus. */
object MailClient {

    class FetchResult(
        val state: Map<Long, Pair<Boolean, Boolean>>, // uid -> (gelesen, markiert)
        val fresh: List<MessageEntity>,
        val minUid: Long,
        /** Ältere, auf dem Gerät gespeicherte Nachrichten, die es auf dem Server noch gibt: uid -> (gelesen, markiert). */
        val olderState: Map<Long, Pair<Boolean, Boolean>> = emptyMap(),
        /** true, wenn die älteren gespeicherten Nachrichten mit dem Server abgeglichen wurden. */
        val olderChecked: Boolean = false
    )

    class BodyResult(
        val text: String,
        val html: String?,
        val attachments: List<AttachmentInfo>,
        val messageId: String?,
        val references: String?
    )

    class OutAttachment(val name: String, val mime: String, val bytes: ByteArray)

    class OutgoingMail(
        val to: String,
        val cc: String,
        val bcc: String,
        val subject: String,
        val body: String,
        val inReplyTo: String?,
        val references: String?,
        val attachments: List<OutAttachment>,
        /** HTML-Fassung; mit Text zusammen als multipart/alternative gesendet. */
        val html: String? = null
    )

    private class PureMimeMessage(session: Session, private val domain: String) : MimeMessage(session) {
        override fun updateMessageID() {
            setHeader("Message-ID", "<" + UUID.randomUUID().toString() + "@" + domain + ">")
        }
    }

    // ---------------------------------------------------------------- Verbindung

    private fun props(host: String, port: Int, security: String, proto: String, oauth: Boolean): Properties {
        val p = Properties()
        if (oauth) {
            p["mail.$proto.auth.mechanisms"] = "XOAUTH2"
            p["mail.$proto.auth.login.disable"] = "true"
            p["mail.$proto.auth.plain.disable"] = "true"
        }
        p["mail.$proto.host"] = host
        p["mail.$proto.port"] = port.toString()
        p["mail.$proto.connectiontimeout"] = "20000"
        p["mail.$proto.timeout"] = "30000"
        p["mail.$proto.writetimeout"] = "30000"
        p["mail.$proto.ssl.checkserveridentity"] = "true"
        p["mail.$proto.auth"] = "true"
        if (security == "SSL") {
            p["mail.$proto.ssl.enable"] = "true"
        } else {
            p["mail.$proto.starttls.enable"] = "true"
            p["mail.$proto.starttls.required"] = "true"
        }
        return p
    }

    /**
     * Eigene Verbindung für IMAP IDLE (nicht die gemeinsam genutzte): Der Lese-Timeout muss länger
     * sein als die Pause zwischen zwei Lebenszeichen (9 Minuten), sonst bricht IDLE ab.
     */
    fun openIdleStore(a: Account, pw: String): Store {
        val p = props(a.imapHost, a.imapPort, a.imapSecurity, "imap", a.authType == "OAUTH_MS")
        p["mail.imap.timeout"] = (15 * 60_000).toString()
        val store = Session.getInstance(p).getStore("imap")
        store.connect(a.imapHost, a.imapPort, a.username, pw)
        return store
    }

    private fun openStore(a: Account, pw: String): Store {
        val session = Session.getInstance(props(a.imapHost, a.imapPort, a.imapSecurity, "imap", a.authType == "OAUTH_MS"))
        val store = session.getStore("imap")
        store.connect(a.imapHost, a.imapPort, a.username, pw)
        return store
    }

    /**
     * Eine offene IMAP-Verbindung pro Konto wird wiederverwendet. Verbindungsaufbau, TLS und Anmeldung
     * kosten je nach Server 1–3 Sekunden; ohne Wiederverwendung fiel das bei jedem Öffnen einer Mail an.
     * Zugriffe auf dasselbe Konto laufen nacheinander (eine Sperre pro Konto).
     */
    private class Cached(val store: Store, var lastUsed: Long)

    private val stores = HashMap<Long, Cached>()
    private val locks = HashMap<Long, Any>()

    private fun lockFor(id: Long): Any = synchronized(locks) { locks.getOrPut(id) { Any() } }

    private fun cachedStore(a: Account, pw: String): Store {
        val c = stores[a.id]
        if (c != null) {
            // Nach längerer Pause prüft isConnected() die Verbindung mit NOOP
            val alive = c.store.isConnectedSafe() // IMAPStore prüft hier per NOOP
            if (alive) {
                c.lastUsed = System.currentTimeMillis()
                return c.store
            }
            try { c.store.close() } catch (e: Exception) { }
            stores.remove(a.id)
        }
        val s = openStore(a, pw)
        stores[a.id] = Cached(s, System.currentTimeMillis())
        return s
    }

    private fun drop(id: Long) {
        val c = stores.remove(id) ?: return
        try { c.store.close() } catch (e: Exception) { }
    }

    /** Verbindung eines Kontos schließen (z. B. beim Entfernen des Kontos). */
    fun disconnect(accountId: Long) {
        synchronized(lockFor(accountId)) { drop(accountId) }
    }

    private inline fun <T> withStore(a: Account, pw: String, block: (Store) -> T): T {
        synchronized(lockFor(a.id)) {
            val store = cachedStore(a, pw)
            try {
                return block(store)
            } catch (e: Exception) {
                // Bei Verbindungsfehlern die Verbindung verwerfen; der nächste Zugriff baut neu auf
                if (e is javax.mail.StoreClosedException || e is javax.mail.FolderClosedException ||
                    e.cause is java.io.IOException || !store.isConnectedSafe()
                ) {
                    drop(a.id)
                }
                throw e
            }
        }
    }

    private fun Store.isConnectedSafe(): Boolean = try { isConnected } catch (e: Exception) { false }

    /** Für Verbindungstests: eigene Verbindung, die danach geschlossen wird. */
    private inline fun <T> withFreshStore(a: Account, pw: String, block: (Store) -> T): T {
        val store = openStore(a, pw)
        try {
            return block(store)
        } finally {
            try { store.close() } catch (e: Exception) { }
        }
    }

    private inline fun <T> withFolder(a: Account, pw: String, path: String, mode: Int, block: (IMAPFolder) -> T): T {
        return withStore(a, pw) { store ->
            val folder = store.getFolder(path) as IMAPFolder
            folder.open(mode)
            try {
                block(folder)
            } finally {
                try {
                    folder.close(false)
                } catch (e: Exception) {
                }
            }
        }
    }

    fun testImap(a: Account, pw: String) {
        withFreshStore(a, pw) { store -> store.isConnected }
    }

    fun testSmtp(a: Account, pw: String) {
        val session = Session.getInstance(props(a.smtpHost, a.smtpPort, a.smtpSecurity, "smtp", a.authType == "OAUTH_MS"))
        val t = session.getTransport("smtp")
        try {
            t.connect(a.smtpHost, a.smtpPort, a.username, pw)
        } finally {
            try {
                t.close()
            } catch (e: Exception) {
            }
        }
    }

    // ---------------------------------------------------------------- Ordner

    fun listFolders(a: Account, pw: String): List<FolderEntity> {
        return withStore(a, pw) { store ->
            val out = ArrayList<FolderEntity>()
            val all = store.defaultFolder.list("*")
            for (f in all) {
                if ((f.type and Folder.HOLDS_MESSAGES) == 0) continue
                val attrs: List<String> = try {
                    (f as IMAPFolder).attributes.toList()
                } catch (e: Exception) {
                    emptyList()
                }
                val role = roleOf(f.fullName, attrs)
                out.add(FolderEntity(a.id, f.fullName, displayName(f.name, role), role, orderOf(role)))
            }
            out
        }
    }

    private fun roleOf(fullName: String, attrs: List<String>): String {
        if (fullName.equals("INBOX", ignoreCase = true)) return "INBOX"
        val lower = attrs.map { it.lowercase() }
        if (lower.contains("\\sent")) return "SENT"
        if (lower.contains("\\drafts")) return "DRAFTS"
        if (lower.contains("\\trash")) return "TRASH"
        if (lower.contains("\\junk")) return "SPAM"
        if (lower.contains("\\archive") || lower.contains("\\all")) return "ARCHIVE"
        val n = fullName.lowercase()
        return when {
            n.contains("sent") || n.contains("gesendet") -> "SENT"
            n.contains("draft") || n.contains("entw") -> "DRAFTS"
            n.contains("trash") || n.contains("papierkorb") || n.contains("gelöscht") || n.contains("deleted") -> "TRASH"
            n.contains("spam") || n.contains("junk") -> "SPAM"
            n.contains("archiv") -> "ARCHIVE"
            else -> "OTHER"
        }
    }

    /** Servername; die Anzeige in der App-Sprache übernimmt folderLabel() in der Oberfläche. */
    private fun displayName(name: String, role: String): String = name

    private fun orderOf(role: String): Int = when (role) {
        "INBOX" -> 0
        "DRAFTS" -> 1
        "SENT" -> 2
        "ARCHIVE" -> 3
        "SPAM" -> 4
        "TRASH" -> 5
        else -> 6
    }

    // ---------------------------------------------------------------- Nachrichtenliste

    fun fetchWindow(a: Account, pw: String, path: String, window: Int, known: Set<Long>): FetchResult {
        return withFolder(a, pw, path, Folder.READ_ONLY) { folder ->
            val total = folder.messageCount
            if (total == 0) {
                FetchResult(emptyMap(), emptyList(), 0L, emptyMap(), true)
            } else {
                val start = maxOf(1, total - window + 1)
                val msgs = folder.getMessages(start, total)
                val fp = FetchProfile()
                fp.add(UIDFolder.FetchProfileItem.UID)
                fp.add(FetchProfile.Item.FLAGS)
                folder.fetch(msgs, fp)

                val state = LinkedHashMap<Long, Pair<Boolean, Boolean>>()
                val fresh = ArrayList<Message>()
                val freshUids = ArrayList<Long>()
                for (m in msgs) {
                    val uid = folder.getUID(m)
                    state[uid] = Pair(m.isSet(Flags.Flag.SEEN), m.isSet(Flags.Flag.FLAGGED))
                    if (!known.contains(uid)) {
                        fresh.add(m)
                        freshUids.add(uid)
                    }
                }
                val entities = ArrayList<MessageEntity>()
                if (fresh.isNotEmpty()) {
                    val fp2 = FetchProfile()
                    fp2.add(FetchProfile.Item.ENVELOPE)
                    fp2.add(FetchProfile.Item.CONTENT_INFO)
                    folder.fetch(fresh.toTypedArray(), fp2)
                    for (i in fresh.indices) {
                        try {
                            entities.add(toEntity(a, path, freshUids[i], fresh[i]))
                        } catch (e: Exception) {
                            // einzelne defekte Nachricht überspringen
                        }
                    }
                }
                val minUid = state.keys.minOrNull() ?: 0L
                // Gespeicherte Nachrichten außerhalb des Fensters abgleichen: auf dem Server (z. B. im Webmail)
                // gelöschte oder verschobene Nachrichten sonst bleiben in der App stehen.
                val older = known.filter { it < minUid }.sorted()
                var olderState: Map<Long, Pair<Boolean, Boolean>> = emptyMap()
                var olderChecked = false
                if (older.isEmpty()) {
                    olderChecked = true
                } else {
                    try {
                        val found = LinkedHashMap<Long, Pair<Boolean, Boolean>>()
                        for (chunk in older.chunked(2000)) {
                            val existing = folder.getMessagesByUID(chunk.toLongArray()).filterNotNull().toTypedArray()
                            if (existing.isNotEmpty()) {
                                val fpo = FetchProfile()
                                fpo.add(UIDFolder.FetchProfileItem.UID)
                                fpo.add(FetchProfile.Item.FLAGS)
                                folder.fetch(existing, fpo)
                                for (m in existing) {
                                    found[folder.getUID(m)] = Pair(m.isSet(Flags.Flag.SEEN), m.isSet(Flags.Flag.FLAGGED))
                                }
                            }
                        }
                        olderState = found
                        olderChecked = true
                    } catch (e: Exception) {
                        // Abgleich nicht möglich; ältere Nachrichten bleiben unverändert
                    }
                }
                FetchResult(state, entities, minUid, olderState, olderChecked)
            }
        }
    }

    private fun toEntity(a: Account, path: String, uid: Long, m: Message): MessageEntity {
        val fromAddress = m.from?.firstOrNull() as? InternetAddress
        val subject = (try { m.subject } catch (e: Exception) { null }) ?: ""
        val to = (try { m.getRecipients(Message.RecipientType.TO) } catch (e: Exception) { null })
            ?.joinToString(", ") { (it as? InternetAddress)?.address ?: it.toString() } ?: ""
        val date = (m.sentDate ?: m.receivedDate)?.time ?: 0L
        // Aus der BODYSTRUCTURE (bereits mit CONTENT_INFO geladen), ohne Inhalte herunterzuladen
        val multipartMixed = try { containsAttachment(m) } catch (e: Exception) { false }
        return MessageEntity(
            accountId = a.id,
            folder = path,
            uid = uid,
            subject = subject,
            fromName = fromAddress?.personal ?: "",
            fromAddr = fromAddress?.address ?: "",
            toText = to,
            date = date,
            seen = m.isSet(Flags.Flag.SEEN),
            flagged = m.isSet(Flags.Flag.FLAGGED),
            hasAttachments = multipartMixed
        )
    }

    // ---------------------------------------------------------------- Nachrichtentext

    fun fetchBody(a: Account, pw: String, path: String, uid: Long): BodyResult {
        return withFolder(a, pw, path, Folder.READ_ONLY) { folder ->
            val m = folder.getMessageByUID(uid) ?: throw MessagingException(T.s(R.string.err_msg_not_on_server))
            val texts = ArrayList<String>()
            val htmls = ArrayList<String>()
            val atts = ArrayList<AttachmentInfo>()
            walk(m, "", texts, htmls, atts)
            val mid = try { m.getHeader("Message-ID")?.firstOrNull() } catch (e: Exception) { null }
            val refs = try { m.getHeader("References")?.firstOrNull() } catch (e: Exception) { null }
            BodyResult(
                texts.joinToString("\n\n"),
                if (htmls.isEmpty()) null else htmls.joinToString("<hr>"),
                atts,
                mid,
                refs
            )
        }
    }

    private enum class Kind { TEXT, HTML, ATTACHMENT, INLINE_IMAGE, SKIP }

    private fun fileNameOf(part: Part): String? = try {
        part.fileName?.let { MimeUtility.decodeText(it) }?.ifBlank { null }
    } catch (e: Exception) {
        null
    }

    private fun mimeOf(part: Part): String = try {
        ContentType(part.contentType).baseType.lowercase()
    } catch (e: Exception) {
        "application/octet-stream"
    }

    private fun contentIdOf(part: Part): String? = try {
        (part as? MimePart)?.contentID
    } catch (e: Exception) {
        null
    }

    /**
     * Einordnung eines einzelnen (nicht mehrteiligen) Teils.
     * Anhang ist: ausdrücklich als Anhang markiert, mit Dateinamen, oder ein Nicht-Text-Teil
     * (z. B. PDF ohne Namen). Ausgenommen sind eingebettete Bilder des HTML-Textes (Content-ID, nicht als Anhang markiert).
     */
    private fun classify(part: Part): Kind {
        val disp = try { part.disposition?.lowercase() } catch (e: Exception) { null }
        val name = fileNameOf(part)
        val mime = mimeOf(part)
        val isAttachDisp = disp == "attachment"
        if (!isAttachDisp && name == null && (mime == "text/plain" || mime == "text/html")) {
            return if (mime == "text/html") Kind.HTML else Kind.TEXT
        }
        if (!isAttachDisp && mime.startsWith("image/") && contentIdOf(part) != null) return Kind.INLINE_IMAGE
        if (isAttachDisp || name != null) return Kind.ATTACHMENT
        if (mime == "message/rfc822" || mime.startsWith("application/") || mime.startsWith("image/") ||
            mime.startsWith("audio/") || mime.startsWith("video/")
        ) return Kind.ATTACHMENT
        return Kind.SKIP
    }

    private fun containsAttachment(part: Part): Boolean {
        if (part.isMimeType("multipart/*")) {
            val mp = part.content as Multipart
            for (i in 0 until mp.count) if (containsAttachment(mp.getBodyPart(i))) return true
            return false
        }
        return classify(part) == Kind.ATTACHMENT
    }

    private fun walk(
        part: Part,
        path: String,
        texts: MutableList<String>,
        htmls: MutableList<String>,
        atts: MutableList<AttachmentInfo>
    ) {
        if (part.isMimeType("multipart/*")) {
            val mp = part.content as Multipart
            for (i in 0 until mp.count) {
                walk(mp.getBodyPart(i), if (path.isEmpty()) "$i" else "$path/$i", texts, htmls, atts)
            }
            return
        }
        when (classify(part)) {
            Kind.TEXT -> texts.add(readText(part))
            Kind.HTML -> htmls.add(readText(part))
            Kind.ATTACHMENT -> {
                val mime = mimeOf(part)
                val ext = when {
                    mime == "message/rfc822" -> "eml"
                    else -> android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
                }
                val size = try { part.size.toLong() } catch (e: Exception) { -1L }
                atts.add(AttachmentInfo(fileNameOf(part) ?: (T.s(R.string.attachment) + "." + ext), size, path, mime))
            }
            Kind.INLINE_IMAGE, Kind.SKIP -> {}
        }
    }

    private fun readText(part: Part): String {
        val cs = try { ContentType(part.contentType).getParameter("charset") } catch (e: Exception) { null }
        val charset: Charset = try {
            if (cs != null) Charset.forName(MimeUtility.javaCharset(cs.trim().trim('"'))) else Charsets.UTF_8
        } catch (e: Exception) {
            Charsets.UTF_8
        }
        return part.inputStream.use { String(it.readBytes(), charset) }
    }

    fun downloadAttachment(a: Account, pw: String, path: String, uid: Long, partPath: String, dest: File) {
        withFolder(a, pw, path, Folder.READ_ONLY) { folder ->
            val m = folder.getMessageByUID(uid) ?: throw MessagingException(T.s(R.string.err_msg_not_on_server))
            var part: Part = m
            if (partPath.isNotEmpty()) {
                for (idx in partPath.split("/")) {
                    part = (part.content as Multipart).getBodyPart(idx.toInt())
                }
            }
            part.inputStream.use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            }
        }
    }

    // ---------------------------------------------------------------- Änderungen

    fun setFlags(a: Account, pw: String, path: String, uid: Long, seen: Boolean?, flagged: Boolean?) {
        withFolder(a, pw, path, Folder.READ_WRITE) { folder ->
            val m = folder.getMessageByUID(uid)
            if (m != null) {
                if (seen != null) m.setFlag(Flags.Flag.SEEN, seen)
                if (flagged != null) m.setFlag(Flags.Flag.FLAGGED, flagged)
            }
        }
    }

    fun delete(a: Account, pw: String, path: String, uid: Long, trashPath: String?) {
        withStore(a, pw) { store ->
            val folder = store.getFolder(path) as IMAPFolder
            folder.open(Folder.READ_WRITE)
            try {
                val m = folder.getMessageByUID(uid)
                if (m != null) {
                    if (trashPath != null && !path.equals(trashPath, ignoreCase = true)) {
                        folder.copyMessages(arrayOf(m), store.getFolder(trashPath))
                    }
                    m.setFlag(Flags.Flag.DELETED, true)
                    folder.expunge()
                }
            } finally {
                try {
                    folder.close(false)
                } catch (e: Exception) {
                }
            }
        }
    }

    /**
     * Suche auf dem Server in Betreff, Absender, Empfänger und Text. Liefert die neuesten Treffer
     * (höchstens [limit]) mit denselben Listendaten wie der normale Abruf.
     */
    fun search(a: Account, pw: String, path: String, q: String, limit: Int = 100): List<MessageEntity> {
        return withFolder(a, pw, path, Folder.READ_ONLY) { folder ->
            val term = javax.mail.search.OrTerm(
                arrayOf(
                    javax.mail.search.SubjectTerm(q),
                    javax.mail.search.FromStringTerm(q),
                    javax.mail.search.RecipientStringTerm(Message.RecipientType.TO, q),
                    javax.mail.search.BodyTerm(q)
                )
            )
            val found = folder.search(term)
            if (found.isEmpty()) {
                emptyList()
            } else {
                val hits = found.sortedBy { it.messageNumber }.takeLast(limit).toTypedArray()
                val fp = FetchProfile()
                fp.add(UIDFolder.FetchProfileItem.UID)
                fp.add(FetchProfile.Item.FLAGS)
                fp.add(FetchProfile.Item.ENVELOPE)
                fp.add(FetchProfile.Item.CONTENT_INFO)
                folder.fetch(hits, fp)
                hits.mapNotNull { m ->
                    try {
                        toEntity(a, path, folder.getUID(m), m)
                    } catch (e: Exception) {
                        null
                    }
                }
            }
        }
    }

    /** Mehrere Nachrichten in einen anderen Ordner verschieben (MOVE, sonst kopieren und entfernen). */
    fun moveMany(a: Account, pw: String, path: String, uids: List<Long>, destPath: String) {
        if (uids.isEmpty()) return
        withStore(a, pw) { store ->
            val folder = store.getFolder(path) as IMAPFolder
            folder.open(Folder.READ_WRITE)
            try {
                val msgs = folder.getMessagesByUID(uids.toLongArray()).filterNotNull().toTypedArray()
                if (msgs.isNotEmpty()) {
                    val dest = store.getFolder(destPath)
                    val canMove = try {
                        (store as com.sun.mail.imap.IMAPStore).hasCapability("MOVE")
                    } catch (e: Exception) {
                        false
                    }
                    if (canMove) {
                        folder.moveMessages(msgs, dest)
                    } else {
                        folder.copyMessages(msgs, dest)
                        folder.setFlags(msgs, Flags(Flags.Flag.DELETED), true)
                        folder.expunge()
                    }
                }
            } finally {
                try { folder.close(false) } catch (e: Exception) { }
            }
        }
    }

    /** Mehrere Nachrichten eines Ordners auf einmal löschen (in den Papierkorb kopieren, dann entfernen). */
    fun deleteMany(a: Account, pw: String, path: String, uids: List<Long>, trashPath: String?) {
        if (uids.isEmpty()) return
        withStore(a, pw) { store ->
            val folder = store.getFolder(path) as IMAPFolder
            folder.open(Folder.READ_WRITE)
            try {
                val msgs = folder.getMessagesByUID(uids.toLongArray()).filterNotNull().toTypedArray()
                if (msgs.isNotEmpty()) {
                    if (trashPath != null && !path.equals(trashPath, ignoreCase = true)) {
                        folder.copyMessages(msgs, store.getFolder(trashPath))
                    }
                    folder.setFlags(msgs, Flags(Flags.Flag.DELETED), true)
                    folder.expunge()
                }
            } finally {
                try { folder.close(false) } catch (e: Exception) { }
            }
        }
    }

    /** Gelesen bzw. Stern für mehrere Nachrichten eines Ordners setzen. */
    fun setFlagMany(a: Account, pw: String, path: String, uids: List<Long>, flag: Flags.Flag, value: Boolean) {
        if (uids.isEmpty()) return
        withFolder(a, pw, path, Folder.READ_WRITE) { folder ->
            val msgs = folder.getMessagesByUID(uids.toLongArray()).filterNotNull().toTypedArray()
            if (msgs.isNotEmpty()) folder.setFlags(msgs, Flags(flag), value)
        }
    }

    // ---------------------------------------------------------------- Senden

    fun send(a: Account, pw: String, mail: OutgoingMail): MimeMessage {
        val session = Session.getInstance(props(a.smtpHost, a.smtpPort, a.smtpSecurity, "smtp", a.authType == "OAUTH_MS"))
        val msg = buildMessage(a, session, mail, strict = true)
        val transport = session.getTransport("smtp")
        try {
            transport.connect(a.smtpHost, a.smtpPort, a.username, pw)
            transport.sendMessage(msg, msg.allRecipients)
        } finally {
            try {
                transport.close()
            } catch (e: Exception) {
            }
        }
        return msg
    }

    /** Nachricht zusammensetzen (für Versand und Entwurf). strict = false lässt unfertige Adressen zu. */
    private fun buildMessage(a: Account, session: Session, mail: OutgoingMail, strict: Boolean): MimeMessage {
        val msg = PureMimeMessage(session, a.email.substringAfter('@'))
        if (a.displayName.isBlank()) {
            msg.setFrom(InternetAddress(a.email))
        } else {
            msg.setFrom(InternetAddress(a.email, a.displayName, "UTF-8"))
        }
        if (mail.to.isNotBlank()) msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(norm(mail.to), strict))
        if (mail.cc.isNotBlank()) msg.setRecipients(Message.RecipientType.CC, InternetAddress.parse(norm(mail.cc), strict))
        if (mail.bcc.isNotBlank()) msg.setRecipients(Message.RecipientType.BCC, InternetAddress.parse(norm(mail.bcc), strict))
        msg.setSubject(mail.subject, "UTF-8")
        msg.sentDate = Date()
        if (!mail.inReplyTo.isNullOrBlank()) msg.setHeader("In-Reply-To", mail.inReplyTo)
        if (!mail.references.isNullOrBlank()) msg.setHeader("References", mail.references)

        // Inhalt: nur Text, oder Text und HTML als Alternativen (der Empfänger zeigt, was er kann)
        val alt: MimeMultipart? = if (mail.html.isNullOrBlank()) null else MimeMultipart("alternative").apply {
            addBodyPart(MimeBodyPart().apply { setText(mail.body, "UTF-8") })
            addBodyPart(MimeBodyPart().apply { setText(mail.html, "UTF-8", "html") })
        }
        if (mail.attachments.isEmpty()) {
            if (alt == null) msg.setText(mail.body, "UTF-8") else msg.setContent(alt)
        } else {
            val mp = MimeMultipart("mixed")
            val content = MimeBodyPart()
            if (alt == null) content.setText(mail.body, "UTF-8") else content.setContent(alt)
            mp.addBodyPart(content)
            for (att in mail.attachments) {
                val bp = MimeBodyPart()
                bp.dataHandler = DataHandler(ByteArrayDataSource(att.bytes, att.mime))
                bp.fileName = MimeUtility.encodeText(att.name, "UTF-8", null)
                bp.disposition = Part.ATTACHMENT
                mp.addBodyPart(bp)
            }
            msg.setContent(mp)
        }
        msg.saveChanges()
        return msg
    }

    // ---------------------------------------------------------------- Entwürfe

    /**
     * Entwurf im Entwürfe-Ordner ablegen (Markierung \\Draft). Der Kopf X-PureMail-Draft verbindet alle
     * gespeicherten Fassungen desselben Entwurfs; ältere Fassungen werden danach entfernt.
     * Liefert die UID der neuen Fassung, wenn der Server sie meldet (UIDPLUS), sonst -1.
     */
    fun saveDraft(a: Account, pw: String, path: String, mail: OutgoingMail, key: String): Long {
        return withStore(a, pw) { store ->
            val msg = buildMessage(a, Session.getInstance(Properties()), mail, strict = false)
            msg.setHeader("X-PureMail-Draft", key)
            msg.saveChanges()
            msg.setFlag(Flags.Flag.DRAFT, true)
            msg.setFlag(Flags.Flag.SEEN, true)
            val folder = store.getFolder(path) as IMAPFolder
            if (!folder.exists()) folder.create(Folder.HOLDS_MESSAGES)
            val res = try {
                folder.appendUIDMessages(arrayOf<Message>(msg))
            } catch (e: MessagingException) {
                folder.appendMessages(arrayOf<Message>(msg))
                null
            }
            val newUid = res?.firstOrNull()?.uid ?: -1L
            // ältere Fassungen dieses Entwurfs entfernen
            try {
                removeDraftVersions(folder, key, keepUid = newUid)
            } catch (e: Exception) {
                // Server unterstützt die Suche nach dem Kopf nicht; die Fassungen werden dann über die UID entfernt
            }
            newUid
        }
    }

    /** Alle Fassungen eines Entwurfs (über den Kopf) und die genannten UIDs endgültig löschen. */
    fun deleteDrafts(a: Account, pw: String, path: String, key: String?, uids: List<Long>) {
        withStore(a, pw) { store ->
            val folder = store.getFolder(path) as IMAPFolder
            if (!folder.exists()) return@withStore
            folder.open(Folder.READ_WRITE)
            try {
                val list = ArrayList<Message>()
                if (uids.isNotEmpty()) list.addAll(folder.getMessagesByUID(uids.toLongArray()).filterNotNull())
                if (key != null) {
                    try {
                        list.addAll(folder.search(javax.mail.search.HeaderTerm("X-PureMail-Draft", key)))
                    } catch (e: Exception) {
                    }
                }
                if (list.isNotEmpty()) {
                    folder.setFlags(list.toTypedArray(), Flags(Flags.Flag.DELETED), true)
                    folder.expunge()
                }
            } finally {
                try { folder.close(false) } catch (e: Exception) { }
            }
        }
    }

    private fun removeDraftVersions(folder: IMAPFolder, key: String, keepUid: Long) {
        folder.open(Folder.READ_WRITE)
        try {
            val hits = folder.search(javax.mail.search.HeaderTerm("X-PureMail-Draft", key))
            if (hits.size <= 1 && keepUid < 0) return
            val withUid = hits.map { Pair(folder.getUID(it), it) }
            // die neueste Fassung behalten: gemeldete UID, sonst die höchste
            val keep = if (keepUid > 0) keepUid else withUid.maxOfOrNull { it.first } ?: -1L
            val old = withUid.filter { it.first != keep }.map { it.second }
            if (old.isNotEmpty()) {
                folder.setFlags(old.toTypedArray(), Flags(Flags.Flag.DELETED), true)
                folder.expunge()
            }
        } finally {
            try { folder.close(false) } catch (e: Exception) { }
        }
    }

    /** Empfänger, Bezüge und Entwurfskennung eines gespeicherten Entwurfs. */
    class DraftHeaders(
        val to: String, val cc: String, val bcc: String,
        val inReplyTo: String?, val references: String?, val key: String?
    )

    fun draftHeaders(a: Account, pw: String, path: String, uid: Long): DraftHeaders? {
        return withFolder(a, pw, path, Folder.READ_ONLY) { folder ->
            val m = folder.getMessageByUID(uid) as? MimeMessage
            if (m == null) {
                null
            } else {
                fun addr(t: Message.RecipientType): String =
                    (m.getRecipients(t) ?: emptyArray()).joinToString(", ") { (it as? InternetAddress)?.toUnicodeString() ?: it.toString() }
                fun header(n: String): String? = try { m.getHeader(n)?.firstOrNull() } catch (e: Exception) { null }
                DraftHeaders(
                    addr(Message.RecipientType.TO), addr(Message.RecipientType.CC), addr(Message.RecipientType.BCC),
                    header("In-Reply-To"), header("References"), header("X-PureMail-Draft")
                )
            }
        }
    }

    private fun norm(s: String): String = s.replace(';', ',')

    fun appendToSent(a: Account, pw: String, sentPath: String, msg: MimeMessage) {
        withStore(a, pw) { store ->
            val folder = store.getFolder(sentPath)
            msg.setFlag(Flags.Flag.SEEN, true)
            folder.appendMessages(arrayOf<Message>(msg))
        }
    }
}
