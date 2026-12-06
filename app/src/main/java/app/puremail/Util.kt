package app.puremail

import android.graphics.Color
import android.text.Html
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.mail.AuthenticationFailedException
import javax.mail.MessagingException
import javax.net.ssl.SSLException

val ACCOUNT_COLORS = intArrayOf(
    Color.parseColor("#1E88E5"),
    Color.parseColor("#43A047"),
    Color.parseColor("#F4511E"),
    Color.parseColor("#8E24AA"),
    Color.parseColor("#FFB300"),
    Color.parseColor("#00897B")
)

fun friendly(e: Throwable): String = when (e) {
    is AuthenticationFailedException -> T.s(R.string.err_auth, e.message ?: "")
    is MessagingException -> if ((e.message ?: "").contains("No login methods supported", ignoreCase = true)) {
        T.s(R.string.err_no_password_login)
    } else {
        val n = e.nextException
        if (n != null && n !== e) friendly(n) else (e.message ?: T.s(R.string.err_mail))
    }
    is UnknownHostException -> T.s(R.string.err_host, e.message ?: "")
    is SocketTimeoutException -> T.s(R.string.err_timeout)
    is SSLException -> T.s(R.string.err_ssl, e.message ?: "")
    else -> e.message ?: e.javaClass.simpleName
}

fun htmlToText(html: String?): String {
    if (html.isNullOrBlank()) return ""
    // <style>, <script> und <head> entfernen: sonst landen CSS-Regeln im Text
    val doc = org.jsoup.Jsoup.parse(html)
    doc.select("style, script, head, title, meta, link").remove()
    return Html.fromHtml(doc.body().html(), Html.FROM_HTML_MODE_LEGACY).toString()
        .replace("\uFFFC", "") // Platzhalterzeichen für Bilder
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()
}

private val subjectPrefix = Regex("^\\s*((re|aw|fw|fwd|wg|antw|sv|tr)(\\[\\d+\\])?\\s*:\\s*)+", RegexOption.IGNORE_CASE)

fun normalizeSubject(s: String): String = subjectPrefix.replace(s, "").trim().lowercase()

fun formatDate(ms: Long): String {
    if (ms <= 0L) return ""
    val now = Calendar.getInstance()
    val d = Calendar.getInstance()
    d.timeInMillis = ms
    val loc = Locale.getDefault()
    val sameYear = now.get(Calendar.YEAR) == d.get(Calendar.YEAR)
    return when {
        sameYear && now.get(Calendar.DAY_OF_YEAR) == d.get(Calendar.DAY_OF_YEAR) ->
            DateFormat.getTimeInstance(DateFormat.SHORT, loc).format(Date(ms))
        sameYear ->
            SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(loc, "dMMM"), loc).format(Date(ms))
        else -> DateFormat.getDateInstance(DateFormat.SHORT, loc).format(Date(ms))
    }
}

fun fullDate(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

fun langName(tag: String): String {
    val n = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault())
    return if (n.isBlank()) tag else n
}
