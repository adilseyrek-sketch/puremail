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

    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}
