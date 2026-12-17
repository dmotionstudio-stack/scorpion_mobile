package tech.scorpionai.phone

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why the app closed. A crash in the app's own code is written to a file as it happens; a close by the system (out of memory, a crash inside
 * the model's native code) leaves no stack at all, so on Android 11 and later the system's own record of how the last runs ended is read.
 * Menu, Last crash shows both.
 */
object CrashLog {
    private fun file(c: Context) = File(c.filesDir, "crash.txt")

    fun install(c: Context) {
        val app = c.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                file(app).writeText("$stamp on ${thread.name}\n" + error.stackTraceToString().take(4000))
            } catch (_: Throwable) { /* nothing more can be done */ }
            previous?.uncaughtException(thread, error)
        }
    }

    /** A short report: the app's own last crash, then how the system says the last runs ended. */
    fun report(c: Context): String {
        val out = StringBuilder()
        try {
            val f = file(c)
            if (f.exists()) out.append("Crash in the app:\n").append(f.readText().take(1500)).append("\n\n")
        } catch (_: Throwable) { /* none */ }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val list = am.getHistoricalProcessExitReasons(c.packageName, 0, 5)
                for (e in list) {
                    val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(e.timestamp))
                    out.append(stamp).append("  ").append(reason(e.reason))
                    if (!e.description.isNullOrBlank()) out.append(": ").append(e.description)
                    out.append("  (memory ").append(e.pss / 1024).append(" MB)\n")
                }
            } catch (_: Throwable) { /* not available */ }
        }
        return out.toString().ifBlank { "Nothing recorded yet." }
    }

    private fun reason(r: Int): String = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "crash in the app"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash in native code (the model or the voice)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "closed by the system: low memory"
        ApplicationExitInfo.REASON_ANR -> "not responding"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by a signal"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "too many resources used"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by you"
        ApplicationExitInfo.REASON_USER_STOPPED -> "stopped by you"
        ApplicationExitInfo.REASON_EXIT_SELF -> "the app closed itself"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "a service it needs stopped"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "a permission changed"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
        else -> "other ($r)"
    }
}
