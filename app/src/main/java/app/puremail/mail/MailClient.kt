package app.puremail.mail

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
import javax.mail.internet.MimeUtility
import javax.mail.util.ByteArrayDataSource

/** Synchroner IMAP/SMTP-Zugriff. Aufrufe immer von einem Hintergrund-Thread aus. */
object MailClient {

    class FetchResult(
        val state: Map<Long, Pair<Boolean, Boolean>>, // uid -> (gelesen, markiert)
        val fresh: List<MessageEntity>,
        val minUid: Long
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
        val attachments: List<OutAttachment>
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

    private fun openStore(a: Account, pw: String): Store {
        val session = Session.getInstance(props(a.imapHost, a.imapPort, a.imapSecurity, "imap", a.authType == "OAUTH_MS"))
        val store = session.getStore("imap")
        store.connect(a.imapHost, a.imapPort, a.username, pw)
        return store
    }

    private inline fun <T> withStore(a: Account, pw: String, block: (Store) -> T): T {
        val store = openStore(a, pw)
        try {
            return block(store)
        } finally {
            try {
                store.close()
            } catch (e: Exception) {
            }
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
        withStore(a, pw) { store -> store.isConnected }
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

    private fun displayName(name: String, role: String): String = when (role) {
        "INBOX" -> "Posteingang"
        "SENT" -> "Gesendet"
        "DRAFTS" -> "Entwürfe"
        "TRASH" -> "Papierkorb"
        "SPAM" -> "Spam"
        "ARCHIVE" -> "Archiv"
        else -> name
    }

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
                FetchResult(emptyMap(), emptyList(), 0L)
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
                FetchResult(state, entities, state.keys.minOrNull() ?: 0L)
            }
        }
    }

    private fun toEntity(a: Account, path: String, uid: Long, m: Message): MessageEntity {
        val fromAddress = m.from?.firstOrNull() as? InternetAddress
        val subject = (try { m.subject } catch (e: Exception) { null }) ?: ""
        val to = (try { m.getRecipients(Message.RecipientType.TO) } catch (e: Exception) { null })
            ?.joinToString(", ") { (it as? InternetAddress)?.address ?: it.toString() } ?: ""
        val date = (m.sentDate ?: m.receivedDate)?.time ?: 0L
        val multipartMixed = try { m.isMimeType("multipart/mixed") } catch (e: Exception) { false }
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
            val m = folder.getMessageByUID(uid) ?: throw MessagingException("Nachricht auf dem Server nicht gefunden")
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
        val disp = try { part.disposition } catch (e: Exception) { null }
        val fileName = try { part.fileName?.let { MimeUtility.decodeText(it) } } catch (e: Exception) { null }
        val attachmentDisp = "attachment".equals(disp, ignoreCase = true)
        val isPlain = part.isMimeType("text/plain")
        val isHtml = part.isMimeType("text/html")
        if ((isPlain || isHtml) && !attachmentDisp && fileName == null) {
            val t = readText(part)
            if (isHtml) htmls.add(t) else texts.add(t)
        } else if (fileName != null || attachmentDisp) {
            val mime = try { ContentType(part.contentType).baseType.lowercase() } catch (e: Exception) { "application/octet-stream" }
            val size = try { part.size.toLong() } catch (e: Exception) { -1L }
            atts.add(AttachmentInfo(fileName ?: "Anhang", size, path, mime))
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
            val m = folder.getMessageByUID(uid) ?: throw MessagingException("Nachricht auf dem Server nicht gefunden")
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

    // ---------------------------------------------------------------- Senden

    fun send(a: Account, pw: String, mail: OutgoingMail): MimeMessage {
        val session = Session.getInstance(props(a.smtpHost, a.smtpPort, a.smtpSecurity, "smtp", a.authType == "OAUTH_MS"))
        val msg = PureMimeMessage(session, a.email.substringAfter('@'))
        if (a.displayName.isBlank()) {
            msg.setFrom(InternetAddress(a.email))
        } else {
            msg.setFrom(InternetAddress(a.email, a.displayName, "UTF-8"))
        }
        msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(norm(mail.to)))
        if (mail.cc.isNotBlank()) msg.setRecipients(Message.RecipientType.CC, InternetAddress.parse(norm(mail.cc)))
        if (mail.bcc.isNotBlank()) msg.setRecipients(Message.RecipientType.BCC, InternetAddress.parse(norm(mail.bcc)))
        msg.setSubject(mail.subject, "UTF-8")
        msg.sentDate = Date()
        if (!mail.inReplyTo.isNullOrBlank()) msg.setHeader("In-Reply-To", mail.inReplyTo)
        if (!mail.references.isNullOrBlank()) msg.setHeader("References", mail.references)

        if (mail.attachments.isEmpty()) {
            msg.setText(mail.body, "UTF-8")
        } else {
            val mp = MimeMultipart("mixed")
            val textPart = MimeBodyPart()
            textPart.setText(mail.body, "UTF-8")
            mp.addBodyPart(textPart)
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

    private fun norm(s: String): String = s.replace(';', ',')

    fun appendToSent(a: Account, pw: String, sentPath: String, msg: MimeMessage) {
        withStore(a, pw) { store ->
            val folder = store.getFolder(sentPath)
            msg.setFlag(Flags.Flag.SEEN, true)
            folder.appendMessages(arrayOf<Message>(msg))
        }
    }
}
