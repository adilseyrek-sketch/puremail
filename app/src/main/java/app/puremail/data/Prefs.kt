package app.puremail.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow

class BoolPref(private val sp: SharedPreferences, private val key: String, default: Boolean) {
    val flow = MutableStateFlow(sp.getBoolean(key, default))
    fun set(value: Boolean) {
        sp.edit().putBoolean(key, value).apply()
        flow.value = value
    }
}

class StrPref(private val sp: SharedPreferences, private val key: String, default: String) {
    val flow = MutableStateFlow(sp.getString(key, default) ?: default)
    fun set(value: String) {
        sp.edit().putString(key, value).apply()
        flow.value = value
    }
}

class IntPref(private val sp: SharedPreferences, private val key: String, default: Int) {
    val flow = MutableStateFlow(sp.getInt(key, default))
    fun set(value: Int) {
        sp.edit().putInt(key, value).apply()
        flow.value = value
    }
}

/**
 * Alle Einstellungen. Alles, was die Darstellung der Mails verändert
 * (gemeinsamer Posteingang, Threads, wichtige Absender, Übersetzung, Bilder),
 * ist standardmäßig AUS.
 */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val unifiedInbox = BoolPref(sp, "unified_inbox", false)
    /** Seitenmenü: "accounts" = je Konto alle Ordner, "grouped" = Posteingänge oben, Ordnertypen gebündelt */
    val drawerLayout = StrPref(sp, "drawer_layout", "accounts")
    val threads = BoolPref(sp, "threads", false)
    val vipFirst = BoolPref(sp, "vip_first", false)
    val autoTranslate = BoolPref(sp, "auto_translate", false)
    val translateTarget = StrPref(sp, "translate_target", "de")
    /** Sprachen (BCP-47, kommagetrennt), aus denen nicht automatisch übersetzt wird. */
    val translateExclude = StrPref(sp, "translate_exclude", "")
    /** Design: "system", "light" oder "dark" */
    val themeMode = StrPref(sp, "theme_mode", "system")
    /** HTML-Mails im dunklen Design ebenfalls dunkel darstellen */
    val darkMail = BoolPref(sp, "dark_mail", true)
    val loadImages = BoolPref(sp, "load_images", false)
    val syncMinutes = IntPref(sp, "sync_minutes", 30)
    val notifications = BoolPref(sp, "notifications", true)
    val notifAsked = BoolPref(sp, "notif_asked", false)
    val contactsAsked = BoolPref(sp, "contacts_asked", false)
    /** Signatur: "none" = keine, "master" = eine für alle Konten, "account" = je Konto eigene */
    val signatureMode = StrPref(sp, "signature_mode", "none")
    val masterSignature = StrPref(sp, "signature_master", "")
    /** Letzte Suchbegriffe, neueste zuerst, durch Zeilenumbruch getrennt (höchstens 5). */
    val recentSearches = StrPref(sp, "recent_searches", "")
    private val sigFlows = HashMap<Long, StrPref>()
    fun accountSignature(id: Long): StrPref = synchronized(sigFlows) {
        sigFlows.getOrPut(id) { StrPref(sp, "signature_acc_$id", "") }
    }

    /** Hinweis auf Xiaomi-Autostart wurde einmal gezeigt */
    val autostartHinted = BoolPref(sp, "autostart_hinted", false)
}

/** Passwörter liegen verschlüsselt (Android Keystore, AES-256), nie in der Datenbank. */
class CredentialStore(ctx: Context) {
    private val sp: SharedPreferences = EncryptedSharedPreferences.create(
        ctx,
        "credentials",
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun get(accountId: Long): String = sp.getString("pw_$accountId", "") ?: ""

    fun set(accountId: Long, password: String) {
        sp.edit().putString("pw_$accountId", password).apply()
    }

    fun remove(accountId: Long) {
        sp.edit().remove("pw_$accountId").remove("oauth_$accountId").apply()
    }

    /** OAuth-Tokens als JSON: {"a": access, "r": refresh, "e": ablaufzeit} */
    fun getOAuth(accountId: Long): String? = sp.getString("oauth_$accountId", null)

    fun setOAuth(accountId: Long, json: String) {
        sp.edit().putString("oauth_$accountId", json).commit()
    }
}
