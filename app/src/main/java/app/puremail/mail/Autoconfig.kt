package app.puremail.mail

import android.net.Uri
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class ServerConfig(
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: String, // "SSL" oder "STARTTLS"
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: String,
    val usernameIsEmail: Boolean = true,
    val appendSent: Boolean = true,
    val note: String? = null,
    val guessed: Boolean = false
)

/**
 * Ermittelt die Servereinstellungen aus E-Mail-Adresse:
 * 1. eingebaute Tabelle bekannter Anbieter
 * 2. Mozilla-ISP-Datenbank (autoconfig.thunderbird.net)
 * 3. Autoconfig des Anbieters selbst (autoconfig.<domain>, .well-known)
 * 4. Vermutung imap.<domain> / smtp.<domain> (wird beim Verbindungstest geprüft)
 * Nur IMAP, kein POP3.
 */
object Autoconfig {

    private val table = HashMap<String, ServerConfig>()

    private fun add(
        domains: List<String>,
        imap: String,
        smtp: String,
        smtpPort: Int,
        smtpSec: String,
        appendSent: Boolean = true,
        note: String? = null
    ) {
        val cfg = ServerConfig(imap, 993, "SSL", smtp, smtpPort, smtpSec, true, appendSent, note)
        for (d in domains) table[d] = cfg
    }

    init {
        add(
            listOf("gmail.com", "googlemail.com"),
            "imap.gmail.com", "smtp.gmail.com", 465, "SSL", false,
            "Gmail verlangt ein App-Passwort (nicht das normale Kennwort)."
        )
        add(
            listOf(
                "outlook.com", "outlook.de", "hotmail.com", "hotmail.de",
                "live.com", "live.de", "msn.com"
            ),
            "outlook.office365.com", "smtp-mail.outlook.com", 587, "STARTTLS", false,
            "Microsoft verlangt für IMAP meist OAuth; die Anmeldung mit Passwort kann abgelehnt werden."
        )
        add(
            listOf("yahoo.com", "yahoo.de", "yahoo.co.uk", "ymail.com"),
            "imap.mail.yahoo.com", "smtp.mail.yahoo.com", 465, "SSL", true,
            "Yahoo verlangt ein App-Passwort."
        )
        add(
            listOf("icloud.com", "me.com", "mac.com"),
            "imap.mail.me.com", "smtp.mail.me.com", 587, "STARTTLS", true,
            "iCloud verlangt ein app-spezifisches Passwort."
        )
        add(
            listOf("gmx.de", "gmx.net", "gmx.at", "gmx.ch", "gmx.com"),
            "imap.gmx.net", "mail.gmx.net", 587, "STARTTLS", true,
            "Bei GMX muss der IMAP-Zugriff ggf. in den Einstellungen aktiviert sein."
        )
        add(
            listOf("web.de"),
            "imap.web.de", "smtp.web.de", 587, "STARTTLS", true,
            "Bei WEB.DE muss der IMAP-Zugriff ggf. in den Einstellungen aktiviert sein."
        )
        add(
            listOf("t-online.de", "magenta.de"),
            "secureimap.t-online.de", "securesmtp.t-online.de", 465, "SSL", true,
            "T-Online verlangt ein separates E-Mail-Passwort für Programme."
        )
        add(listOf("freenet.de"), "mx.freenet.de", "mx.freenet.de", 587, "STARTTLS")
        add(listOf("posteo.de", "posteo.net"), "posteo.de", "posteo.de", 587, "STARTTLS")
        add(listOf("mailbox.org"), "imap.mailbox.org", "smtp.mailbox.org", 465, "SSL")
        add(
            listOf("1und1.de", "online.de", "ionos.de", "ionos.com"),
            "imap.ionos.de", "smtp.ionos.de", 587, "STARTTLS"
        )
        add(listOf("strato.de"), "imap.strato.de", "smtp.strato.de", 465, "SSL")
        add(listOf("aol.com"), "imap.aol.com", "smtp.aol.com", 465, "SSL")
        add(listOf("zoho.com", "zohomail.com"), "imap.zoho.com", "smtp.zoho.com", 465, "SSL")
        add(listOf("fastmail.com", "fastmail.fm"), "imap.fastmail.com", "smtp.fastmail.com", 465, "SSL")
        add(listOf("yandex.com", "yandex.ru", "ya.ru"), "imap.yandex.com", "smtp.yandex.com", 465, "SSL")
    }

    suspend fun detect(email: String): ServerConfig = withContext(Dispatchers.IO) {
        val domain = email.substringAfter('@').trim().lowercase()
        val known = table[domain]
        if (known != null) {
            known
        } else {
            val enc = Uri.encode(email.trim())
            val urls = listOf(
                "https://autoconfig.thunderbird.net/v1.1/$domain",
                "https://autoconfig.$domain/mail/config-v1.1.xml?emailaddress=$enc",
                "https://$domain/.well-known/autoconfig/mail/config-v1.1.xml?emailaddress=$enc"
            )
            var found: ServerConfig? = null
            for (u in urls) {
                if (found != null) break
                found = try {
                    fetch(u, domain)
                } catch (e: Exception) {
                    null
                }
            }
            found ?: ServerConfig(
                "imap.$domain", 993, "SSL",
                "smtp.$domain", 587, "STARTTLS",
                usernameIsEmail = true,
                appendSent = true,
                note = "Einstellungen wurden vermutet.",
                guessed = true
            )
        }
    }

    private fun fetch(url: String, domain: String): ServerConfig? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.instanceFollowRedirects = true
        try {
            if (conn.responseCode != 200) return null
            return conn.inputStream.use { parse(it, domain) }
        } finally {
            conn.disconnect()
        }
    }

    private class Srv {
        var host: String? = null
        var port: Int? = null
        var sock: String? = null
        var user: String? = null
    }

    private fun parse(input: InputStream, domain: String): ServerConfig? {
        val p = Xml.newPullParser()
        p.setInput(input, null)
        val imap = Srv()
        val smtp = Srv()
        var section: Srv? = null
        var tag = ""
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                tag = p.name
                if (tag == "incomingServer") {
                    section = if (p.getAttributeValue(null, "type") == "imap" && imap.host == null) imap else null
                } else if (tag == "outgoingServer") {
                    section = if (p.getAttributeValue(null, "type") == "smtp" && smtp.host == null) smtp else null
                }
            } else if (ev == XmlPullParser.TEXT) {
                val t = p.text.trim()
                val s = section
                if (t.isNotEmpty() && s != null) {
                    when (tag) {
                        "hostname" -> s.host = t.replace("%EMAILDOMAIN%", domain)
                        "port" -> s.port = t.toIntOrNull()
                        "socketType" -> s.sock = t
                        "username" -> s.user = t
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                if (p.name == "incomingServer" || p.name == "outgoingServer") section = null
                tag = ""
            }
            ev = p.next()
        }
        val ih = imap.host
        val sh = smtp.host
        val isec = secOf(imap.sock)
        val ssec = secOf(smtp.sock)
        if (ih == null || sh == null || isec == null || ssec == null) return null
        val userIsEmail = imap.user?.contains("LOCALPART") != true
        return ServerConfig(
            ih, imap.port ?: 993, isec,
            sh, smtp.port ?: 587, ssec,
            usernameIsEmail = userIsEmail,
            appendSent = true
        )
    }

    private fun secOf(sock: String?): String? = when (sock?.uppercase()) {
        "SSL" -> "SSL"
        "STARTTLS" -> "STARTTLS"
        else -> null // "plain" wird nicht akzeptiert
    }
}
