package app.puremail

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.puremail.data.MailRepository
import java.util.concurrent.TimeUnit
import javax.activation.CommandMap
import javax.activation.MailcapCommandMap

const val CHANNEL_MAIL = "mail"

class PureMailApp : Application() {

    val repo: MailRepository by lazy { MailRepository(this) }

    override fun onCreate() {
        super.onCreate()
        initMailcap()
        createChannel()
        SyncScheduler.apply(this, repo.prefs.syncMinutes.flow.value)
    }

    /** JavaMail braucht auf Android die Content-Handler explizit. */
    private fun initMailcap() {
        try {
            val mc = CommandMap.getDefaultCommandMap() as MailcapCommandMap
            mc.addMailcap("text/html;; x-java-content-handler=com.sun.mail.handlers.text_html")
            mc.addMailcap("text/xml;; x-java-content-handler=com.sun.mail.handlers.text_xml")
            mc.addMailcap("text/plain;; x-java-content-handler=com.sun.mail.handlers.text_plain")
            mc.addMailcap("multipart/*;; x-java-content-handler=com.sun.mail.handlers.multipart_mixed")
            mc.addMailcap("message/rfc822;; x-java-content-handler=com.sun.mail.handlers.message_rfc822")
            CommandMap.setDefaultCommandMap(mc)
        } catch (e: Exception) {
            // ohne Handler schlagen Multipart-Zugriffe fehl; Fehler zeigt sich dann beim Abruf
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL_MAIL, "Neue Nachrichten", NotificationManager.IMPORTANCE_DEFAULT)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }
}

object SyncScheduler {
    fun apply(ctx: Context, minutes: Int) {
        val wm = WorkManager.getInstance(ctx)
        if (minutes <= 0) {
            wm.cancelUniqueWork("sync")
        } else {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(minutes.toLong().coerceAtLeast(15L), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}

/** Ruft regelmäßig die Posteingänge ab und meldet neue Nachrichten. Kein Push (IMAP IDLE) in Version 0.1. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val repo = (applicationContext as PureMailApp).repo
        var count = 0
        var lastFrom = ""
        var lastSubject = ""
        for (a in repo.db.accounts().allNow()) {
            try {
                val fresh = repo.syncFolder(a.id, "INBOX", 50)
                count += fresh.size
                val newest = fresh.maxByOrNull { it.date }
                if (newest != null) {
                    lastFrom = newest.fromName.ifBlank { newest.fromAddr }
                    lastSubject = newest.subject
                }
            } catch (e: Exception) {
                // Konto beim nächsten Lauf erneut versuchen
            }
        }
        if (count > 0 && repo.prefs.notifications.flow.value) notifyNew(count, lastFrom, lastSubject)
        return Result.success()
    }

    private fun notifyNew(count: Int, from: String, subject: String) {
        val intent = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)
        val pi = android.app.PendingIntent.getActivity(
            applicationContext, 0, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (count == 1) from else "$count neue Nachrichten"
        val text = if (count == 1) subject else "Zuletzt von $from"
        val n = NotificationCompat.Builder(applicationContext, CHANNEL_MAIL)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(applicationContext).notify(1, n)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS nicht erteilt
        }
    }
}
