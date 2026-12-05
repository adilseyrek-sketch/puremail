package app.puremail.mail

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Anmeldung bei Microsoft (Outlook.com, Hotmail, Live, Microsoft 365) per OAuth 2.0
 * mit PKCE. Microsoft lässt für IMAP/SMTP seit 16.09.2024 keine Passwort-Anmeldung mehr zu.
 */
object MicrosoftOAuth {

    /** Anwendungs-ID (Client) aus der App-Registrierung in Microsoft Entra. */
    const val CLIENT_ID = "d68fb403-e542-40c6-a083-6373e090fc7c"
    const val REDIRECT_URI = "puremail://auth"

    private const val AUTHORITY = "https://login.microsoftonline.com/common/oauth2/v2.0"
    private const val SCOPES =
        "openid email offline_access https://outlook.office.com/IMAP.AccessAsUser.All https://outlook.office.com/SMTP.Send"

    val consumerDomains = setOf(
        "outlook.com", "outlook.de", "hotmail.com", "hotmail.de", "live.com", "live.de", "msn.com"
    )

    fun isMicrosoft(email: String): Boolean =
        consumerDomains.contains(email.substringAfter('@').trim().lowercase())

    fun configured(): Boolean = !CLIENT_ID.startsWith("PLATZHALTER")

    class Tokens(val access: String, val refresh: String, val expiresAt: Long, val email: String?)

    class Pending(val verifier: String, val state: String, val loginHint: String)

    /** Offene Anmeldung (vom Browser-Rücksprung über MainActivity befüllt). */
    val pending = MutableStateFlow<Pending?>(null)
    val result = MutableStateFlow<Uri?>(null)

    private val random = SecureRandom()

    private fun randomString(bytes: Int): String {
        val b = ByteArray(bytes)
        random.nextBytes(b)
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** Erzeugt die Anmelde-URL und merkt sich Verifier und State. */
    fun begin(loginHint: String): Uri {
        val verifier = randomString(48)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
        val state = randomString(16)
        pending.value = Pending(verifier, state, loginHint)
        result.value = null
        return Uri.parse(
            AUTHORITY + "/authorize" +
                "?client_id=" + enc(CLIENT_ID) +
                "&response_type=code" +
                "&redirect_uri=" + enc(REDIRECT_URI) +
                "&response_mode=query" +
                "&scope=" + enc(SCOPES) +
                "&state=" + enc(state) +
                "&code_challenge=" + enc(challenge) +
                "&code_challenge_method=S256" +
                "&prompt=select_account" +
                "&login_hint=" + enc(loginHint)
        )
    }

    /** Wertet den Rücksprung aus und tauscht den Code gegen Tokens. */
    suspend fun finish(redirect: Uri): Tokens {
        val p = pending.value ?: throw IllegalStateException("Keine laufende Microsoft-Anmeldung.")
        val err = redirect.getQueryParameter("error")
        if (err != null) {
            val desc = redirect.getQueryParameter("error_description") ?: ""
            throw IOException("Microsoft-Anmeldung abgebrochen: $err $desc".trim())
        }
        if (redirect.getQueryParameter("state") != p.state) {
            throw IOException("Microsoft-Anmeldung: ungültige Antwort (state).")
        }
        val code = redirect.getQueryParameter("code") ?: throw IOException("Microsoft-Anmeldung: kein Code erhalten.")
        val json = post(
            "grant_type=authorization_code" +
                "&client_id=" + enc(CLIENT_ID) +
                "&code=" + enc(code) +
                "&redirect_uri=" + enc(REDIRECT_URI) +
                "&code_verifier=" + enc(p.verifier) +
                "&scope=" + enc(SCOPES)
        )
        pending.value = null
        return parseTokens(json, null)
    }

    suspend fun refresh(refreshToken: String): Tokens {
        val json = post(
            "grant_type=refresh_token" +
                "&client_id=" + enc(CLIENT_ID) +
                "&refresh_token=" + enc(refreshToken) +
                "&scope=" + enc(SCOPES)
        )
        return parseTokens(json, refreshToken)
    }

    private fun parseTokens(json: JSONObject, oldRefresh: String?): Tokens {
        val access = json.optString("access_token")
        if (access.isEmpty()) throw IOException("Microsoft hat kein Zugriffstoken geliefert.")
        val refresh = json.optString("refresh_token").ifEmpty { oldRefresh ?: "" }
        val expires = System.currentTimeMillis() + json.optLong("expires_in", 3600L) * 1000L
        return Tokens(access, refresh, expires, emailFromIdToken(json.optString("id_token")))
    }

    private fun emailFromIdToken(idToken: String): String? {
        val parts = idToken.split('.')
        if (parts.size < 2) return null
        return try {
            val payload = JSONObject(String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8))
            payload.optString("email").ifEmpty { payload.optString("preferred_username") }.ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun post(body: String): JSONObject = withContext(Dispatchers.IO) {
        val conn = URL("$AUTHORITY/token").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val ok = conn.responseCode in 200..299
            val text = (if (ok) conn.inputStream else conn.errorStream)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            val json = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
            if (!ok) {
                val desc = json.optString("error_description").ifEmpty { json.optString("error") }.ifEmpty { "HTTP " + conn.responseCode }
                throw IOException("Microsoft-Anmeldung fehlgeschlagen: " + desc.lineSequence().first())
            }
            json
        } finally {
            conn.disconnect()
        }
    }
}
