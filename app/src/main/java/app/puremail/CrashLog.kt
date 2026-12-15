package app.puremail

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hält bei einem Absturz die Fehlermeldung samt Speicherstand fest, damit die Ursache belegt ist
 * und nicht geraten werden muss. Aufbewahrt werden die letzten Berichte (höchstens etwa 60 KB).
 */
object CrashLog {

    private const val NAME = "crash_log.txt"
    private const val MAX_CHARS = 60_000

    fun file(ctx: Context): File = File(ctx.filesDir, NAME)

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                write(app, thread, error)
            } catch (t: Throwable) {
                // Bericht nicht möglich; Absturz normal weiterreichen
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun write(ctx: Context, thread: Thread, error: Throwable) {
        val rt = Runtime.getRuntime()
        val mb = 1024 * 1024
        val version = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        } catch (e: Exception) {
            "?"
        }
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        pw.println("=== " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()) + " ===")
        pw.println("PUREMAIL " + version + ", Android " + android.os.Build.VERSION.RELEASE + ", " + android.os.Build.MODEL)
        pw.println("Thread: " + thread.name)
        pw.println("Heap: used " + (rt.totalMemory() - rt.freeMemory()) / mb + " MB, max " + rt.maxMemory() / mb + " MB")
        error.printStackTrace(pw)
        pw.flush()
        val f = file(ctx)
        val old = if (f.exists()) f.readText() else ""
        f.writeText((sw.toString() + "\n" + old).take(MAX_CHARS))
    }

    fun read(ctx: Context): String? {
        val f = file(ctx)
        return if (f.exists() && f.length() > 0) f.readText() else null
    }

    /**
     * Android führt Buch, warum der App-Prozess zuletzt beendet wurde (ab Android 11).
     * Das unterscheidet einen Absturz in der App (Fehlermeldung oben) von einem Beenden durch das
     * System wegen Speichermangels auf dem Gerät, das die App selbst nicht protokollieren kann.
     * Liefert nur Einträge seit dem letzten Löschen des Berichts.
     */
    fun exitHistory(ctx: Context): String? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val since = ctx.getSharedPreferences("crashlog", Context.MODE_PRIVATE).getLong("cleared", 0L)
        val list = try {
            am.getHistoricalProcessExitReasons(ctx.packageName, 0, 20)
        } catch (e: Exception) {
            return null
        }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        for (x in list) {
            if (x.timestamp <= since) continue
            val name = when (x.reason) {
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY (System: Speicher des Geräts knapp)"
                android.app.ApplicationExitInfo.REASON_CRASH -> "CRASH (Java-Fehler in der App)"
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
                android.app.ApplicationExitInfo.REASON_ANR -> "ANR (reagiert nicht)"
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
                android.app.ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
                android.app.ApplicationExitInfo.REASON_OTHER -> "OTHER"
                else -> continue // selbst beendet, vom Nutzer beendet, Update usw.
            }
            sb.append(fmt.format(Date(x.timestamp))).append("  ").append(name)
            sb.append("  pss=").append(x.pss / 1024).append(" MB  rss=").append(x.rss / 1024).append(" MB")
            sb.append("  importance=").append(x.importance)
            if (!x.description.isNullOrBlank()) sb.append("  ").append(x.description)
            sb.append('\n')
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    /** Fehlermeldungen und Android-Protokoll zusammen; null, wenn nichts vorliegt. */
    fun report(ctx: Context): String? {
        val own = read(ctx)
        val exits = exitHistory(ctx)
        if (own == null && exits == null) return null
        val sb = StringBuilder()
        if (exits != null) sb.append("--- Android: Beendigungen ---\n").append(exits).append('\n')
        if (own != null) sb.append("--- Fehlermeldungen der App ---\n").append(own)
        return sb.toString()
    }

    fun clear(ctx: Context) {
        file(ctx).delete()
        ctx.getSharedPreferences("crashlog", Context.MODE_PRIVATE).edit()
            .putLong("cleared", System.currentTimeMillis()).apply()
    }
}
