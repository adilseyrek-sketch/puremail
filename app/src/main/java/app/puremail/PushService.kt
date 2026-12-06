package app.puremail

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.puremail.data.Account
import app.puremail.mail.MailClient
import com.sun.mail.imap.IMAPFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.mail.Folder
import javax.mail.Store
import javax.mail.event.MessageCountAdapter
import javax.mail.event.MessageCountEvent

/**
 * Sofortige Benachrichtigung per IMAP IDLE: für jedes Konto mit eingeschaltetem Push bleibt eine
 * Verbindung zum Posteingang offen, und der Server meldet neue Mails sofort.
 * Android verlangt dafür einen Vordergrunddienst mit dauerhafter (stiller) Benachrichtigung.
 */
class PushService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loops = HashMap<Long, IdleLoop>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        showForeground(loops.size)
        scope.launch { reconcile() }
        return START_STICKY
    }

    private fun showForeground(count: Int) {
        val open = PendingIntent.getActivity(
            this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (count == 0) T.s(R.string.push_connecting) else T.p(R.plurals.push_waiting, count)
        val n = NotificationCompat.Builder(this, CHANNEL_PUSH)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setContentTitle(T.s(R.string.push_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        ServiceCompat.startForeground(this, 77, n, type)
    }

    /** Startet bzw. beendet die IDLE-Verbindungen passend zu den Konto-Einstellungen. */
    private suspend fun reconcile() {
        val repo = (application as PureMailApp).repo
        val wanted = repo.db.accounts().allNow().filter { it.push }
        val wantedIds = wanted.map { it.id }.toSet()
        synchronized(loops) {
            for (id in loops.keys.filter { it !in wantedIds }) loops.remove(id)?.shutdown()
            for (a in wanted) {
                if (!loops.containsKey(a.id)) {
                    val l = IdleLoop(a.id)
                    loops[a.id] = l
                    l.start()
                }
            }
        }
        if (wanted.isEmpty()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            showForeground(wanted.size)
        }
    }

    override fun onDestroy() {
        synchronized(loops) {
            for (l in loops.values) l.shutdown()
            loops.clear()
        }
        scope.cancel()
        super.onDestroy()
    }

    /** Eine Schleife je Konto: verbinden, IDLE, bei Abbruch mit wachsender Wartezeit neu verbinden. */
    private inner class IdleLoop(private val accountId: Long) : Thread("idle-$accountId") {
        @Volatile private var stopped = false
        @Volatile private var store: Store? = null
        private var keepAlive: Thread? = null

        fun shutdown() {
            stopped = true
            keepAlive?.interrupt()
            try { store?.close() } catch (e: Exception) { }
            interrupt()
        }

        override fun run() {
            val repo = (application as PureMailApp).repo
            var backoff = 15_000L
            while (!stopped) {
                var account: Account? = null
                try {
                    account = runBlocking { repo.db.accounts().get(accountId) } ?: return
                    val a: Account = account
                    if (!a.push) return
                    val pw = runBlocking { repo.secretFor(a) }
                    val s = MailClient.openIdleStore(a, pw)
                    store = s
                    val folder = s.getFolder("INBOX") as IMAPFolder
                    folder.open(Folder.READ_ONLY)
                    folder.addMessageCountListener(object : MessageCountAdapter() {
                        override fun messagesAdded(e: MessageCountEvent) {
                            scope.launch { fetchAndNotify(a) }
                        }
                    })
                    // Mails, die während einer Unterbrechung kamen
                    scope.launch { fetchAndNotify(a) }
                    backoff = 15_000L
                    // Server beenden IDLE nach spätestens 29 Minuten: alle 9 Minuten kurz unterbrechen (NOOP)
                    keepAlive = Thread {
                        try {
                            while (!stopped && folder.isOpen) {
                                Thread.sleep(9 * 60_000L)
                                folder.doCommand { p -> p.simpleCommand("NOOP", null); null }
                            }
                        } catch (e: Exception) {
                        }
                    }.also { it.isDaemon = true; it.start() }
                    while (!stopped && folder.isOpen) {
                        folder.idle()
                    }
                } catch (e: Exception) {
                    // Verbindung verloren (Netzwechsel, Server, abgelaufene Anmeldung): neu versuchen
                } finally {
                    keepAlive?.interrupt()
                    try { store?.close() } catch (e: Exception) { }
                    store = null
                }
                if (stopped) break
                try {
                    Thread.sleep(backoff)
                } catch (e: InterruptedException) {
                    break
                }
                backoff = (backoff * 2).coerceAtMost(5 * 60_000L)
            }
        }

        private suspend fun fetchAndNotify(a: Account) {
            val repo = (application as PureMailApp).repo
            try {
                val fresh = repo.syncFolder(a.id, "INBOX", 100)
                repo.prefetchBodies(a.id, "INBOX", 10)
                if (fresh.isNotEmpty() && repo.prefs.notifications.flow.value) {
                    val newest = fresh.maxByOrNull { it.date } ?: return
                    Notifier.newMail(
                        this@PushService, 1000 + a.id.toInt(), fresh.size,
                        newest.fromName.ifBlank { newest.fromAddr }, newest.subject, a.email,
                        msgId = repo.db.messages().idFor(a.id, newest.folder, newest.uid),
                        accountId = a.id
                    )
                }
            } catch (e: Exception) {
                // nächster Hinweis des Servers oder der periodische Abruf holt es nach
            }
        }
    }

    companion object {
        /** Dienst starten, wenn mindestens ein Konto Push nutzt; der Dienst beendet sich sonst selbst. */
        fun update(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, PushService::class.java))
            } catch (e: Exception) {
                // aus dem Hintergrund nicht erlaubt (Android 12+): beim nächsten Öffnen der App
            }
        }
    }
}

/** Nach dem Einschalten des Handys die Push-Verbindungen wieder aufbauen. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val app = context.applicationContext as PureMailApp
            val pending = goAsync()
            app.repo.scope.launch {
                try {
                    if (app.repo.db.accounts().allNow().any { it.push }) PushService.update(context)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
