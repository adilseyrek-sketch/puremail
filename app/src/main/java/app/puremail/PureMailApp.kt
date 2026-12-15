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
const val CHANNEL_PUSH = "push"

class PureMailApp : Application() {

    val repo: MailRepository by lazy { MailRepository(this) }

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        T.app = this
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
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_MAIL, T.s(R.string.channel_new_mail), NotificationManager.IMPORTANCE_DEFAULT))
            // Dauerhafte, stille Anzeige, solange Push-Verbindungen offen sind (von Android vorgeschrieben)
            val push = NotificationChannel(CHANNEL_PUSH, T.s(R.string.channel_push), NotificationManager.IMPORTANCE_MIN)
            push.setShowBadge(false)
            nm.createNotificationChannel(push)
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

/** Ruft regelmäßig die Posteingänge ab und meldet neue Nachrichten (Konten mit Push meldet PushService sofort). */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val repo = (applicationContext as PureMailApp).repo
        var count = 0
        var lastFrom = ""
        var lastSubject = ""
        var lastMsg: Long? = null
        var lastAccount: Long? = null
        val accountsWithNew = HashSet<Long>()
        for (a in repo.db.accounts().allNow()) {
            try {
                val fresh = repo.syncFolder(a.id, "INBOX", 50)
                count += fresh.size
                val newest = fresh.maxByOrNull { it.date }
                if (newest != null) {
                    lastFrom = newest.fromName.ifBlank { newest.fromAddr }
                    lastSubject = newest.subject
                    lastMsg = repo.db.messages().idFor(a.id, newest.folder, newest.uid)
                    lastAccount = a.id
                    accountsWithNew.add(a.id)
                }
            } catch (e: Exception) {
                // Konto beim nächsten Lauf erneut versuchen
            }
        }
        if (count > 0 && repo.prefs.notifications.flow.value) {
            Notifier.newMail(
                applicationContext, 1, count, lastFrom, lastSubject,
                msgId = lastMsg,
                // neue Mails in mehreren Konten: gemeinsamer Posteingang
                accountId = if (accountsWithNew.size == 1) lastAccount else null
            )
        }
        return Result.success()
    }
}

object Notifier {
    const val ACTION_OPEN = "app.puremail.OPEN_FROM_NOTIFICATION"
    const val EXTRA_MSG = "msgId"
    const val EXTRA_ACCOUNT = "accountId"

    /**
     * Antippen öffnet bei einer einzelnen neuen Mail genau diese Mail,
     * bei mehreren den Posteingang des Kontos (accountId null: gemeinsamer Posteingang).
     */
    fun newMail(
        ctx: Context, id: Int, count: Int, from: String, subject: String, account: String? = null,
        msgId: Long? = null, accountId: Long? = null
    ) {
        val intent = android.content.Intent(ctx, MainActivity::class.java).apply {
            action = ACTION_OPEN
            putExtra(EXTRA_MSG, if (count == 1 && msgId != null) msgId else -1L)
            putExtra(EXTRA_ACCOUNT, accountId ?: -1L)
            addFlags(
                android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                    android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        val pi = android.app.PendingIntent.getActivity(
            ctx, id, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (count == 1) from else T.p(R.plurals.n_new_messages, count)
        val text = if (count == 1) subject else T.s(R.string.notif_latest_from, from)
        val b = NotificationCompat.Builder(ctx, CHANNEL_MAIL)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setAutoCancel(true)
        if (account != null) b.setSubText(account)
        try {
            NotificationManagerCompat.from(ctx).notify(id, b.build())
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS nicht erteilt
        }
    }
}
