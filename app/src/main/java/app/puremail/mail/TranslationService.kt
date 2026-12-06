package app.puremail.mail

import app.puremail.R
import app.puremail.T
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await

/**
 * Übersetzung mit Google ML Kit direkt auf dem Gerät.
 * Kein API-Schlüssel nötig, der Mailtext verlässt das Telefon nicht.
 * Pro Sprache wird einmalig ein Sprachmodell heruntergeladen.
 */
object TranslationService {

    /** Erkannte Sprache als BCP-47-Tag oder null, wenn nicht erkennbar. */
    suspend fun detect(text: String): String? {
        val client = LanguageIdentification.getClient()
        try {
            val tag = client.identifyLanguage(text.take(1000)).await()
            return if (tag == "und") null else tag
        } finally {
            client.close()
        }
    }

    fun supportedLanguages(): List<String> = TranslateLanguage.getAllLanguages()

    /**
     * Übersetzt eine HTML-Mail, ohne ihr Layout anzutasten: nur die sichtbaren Textstellen werden
     * ersetzt. CSS, Skripte, Bilder, Links und Tabellen bleiben unverändert.
     */
    suspend fun translateHtml(html: String, sourceTag: String, targetTag: String): String {
        val src = TranslateLanguage.fromLanguageTag(sourceTag)
            ?: throw IllegalArgumentException(T.s(R.string.err_lang_source, sourceTag))
        val tgt = TranslateLanguage.fromLanguageTag(targetTag)
            ?: throw IllegalArgumentException(T.s(R.string.err_lang_target, targetTag))
        val doc = org.jsoup.Jsoup.parse(html)
        val nodes = ArrayList<org.jsoup.nodes.TextNode>()
        val skip = setOf("style", "script", "head", "title", "code", "pre")
        for (el in doc.getAllElements()) {
            if (skip.contains(el.normalName())) continue
            if (el.parents().any { skip.contains(it.normalName()) }) continue
            for (tn in el.textNodes()) {
                if (tn.text().any { it.isLetter() }) nodes.add(tn)
            }
        }
        val translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(tgt).build()
        )
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            val cache = HashMap<String, String>()
            for (tn in nodes.take(1500)) {
                val raw = tn.wholeText
                val core = raw.trim()
                val done = cache.getOrPut(core) { translator.translate(core).await() }
                // führende/folgende Leerzeichen erhalten, damit Wörter nicht zusammenkleben
                val lead = raw.takeWhile { it.isWhitespace() }
                val trail = raw.takeLastWhile { it.isWhitespace() }
                tn.text(lead + done + trail)
            }
            return doc.outerHtml()
        } finally {
            translator.close()
        }
    }

    suspend fun translate(text: String, sourceTag: String, targetTag: String): String {
        val src = TranslateLanguage.fromLanguageTag(sourceTag)
            ?: throw IllegalArgumentException(T.s(R.string.err_lang_source, sourceTag))
        val tgt = TranslateLanguage.fromLanguageTag(targetTag)
            ?: throw IllegalArgumentException(T.s(R.string.err_lang_target, targetTag))
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(src)
            .setTargetLanguage(tgt)
            .build()
        val translator = Translation.getClient(options)
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            val sb = StringBuilder()
            for (line in text.take(12000).lines()) {
                if (line.isBlank()) {
                    sb.append('\n')
                } else {
                    sb.append(translator.translate(line).await()).append('\n')
                }
            }
            return sb.toString().trim()
        } finally {
            translator.close()
        }
    }
}
