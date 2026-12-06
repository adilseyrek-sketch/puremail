package app.puremail

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/**
 * Zugriff auf die Texte der Oberfläche (res/values-…/strings.xml).
 * Englisch ist der Standard; Deutsch, Türkisch, Spanisch, Französisch und Russisch
 * richten sich nach der Handysprache bzw. der App-Sprache (Android 13+).
 */
object T {
    lateinit var app: Context

    fun s(@StringRes id: Int, vararg args: Any): String = app.getString(id, *args)

    fun p(@PluralsRes id: Int, n: Int): String = app.resources.getQuantityString(id, n, n)
}

/** Anzeigename eines Ordners: Standardordner in der App-Sprache, alle anderen mit ihrem Servernamen. */
fun folderLabel(role: String, name: String): String = when (role) {
    "INBOX" -> T.s(R.string.folder_inbox)
    "SENT" -> T.s(R.string.folder_sent)
    "DRAFTS" -> T.s(R.string.folder_drafts)
    "TRASH" -> T.s(R.string.folder_trash)
    "SPAM" -> T.s(R.string.folder_spam)
    "ARCHIVE" -> T.s(R.string.folder_archive)
    else -> name
}
