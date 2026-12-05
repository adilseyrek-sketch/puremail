package app.puremail.mail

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

    suspend fun translate(text: String, sourceTag: String, targetTag: String): String {
        val src = TranslateLanguage.fromLanguageTag(sourceTag)
            ?: throw IllegalArgumentException("Quellsprache '$sourceTag' wird nicht unterstützt")
        val tgt = TranslateLanguage.fromLanguageTag(targetTag)
            ?: throw IllegalArgumentException("Zielsprache '$targetTag' wird nicht unterstützt")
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
