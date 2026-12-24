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
    private fun file(c: Context, part: String) = File(c.filesDir, if (part.isEmpty()) "crash.txt" else "crash-$part.txt")

    /** [part] names the process when it is not the app itself ("voice"). */
    fun install(c: Context, part: String = "") {
        val app = c.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                file(app, part).writeText("$stamp on ${thread.name}\n" + error.stackTraceToString().take(4000))
            } catch (_: Throwable) { /* nothing more can be done */ }
            previous?.uncaughtException(thread, error)
        }
    }

    /** A short report: the app's own last crash, then how the system says the last runs ended. */
    fun report(c: Context): String {
        val out = StringBuilder()
        out.append("Scorpion ").append(version(c)).append(", ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE).append("\n\n")
        val head = out.length
        for ((part, name) in listOf("" to "the app", "voice" to "the natural voice")) {
            try {
                val f = file(c, part)
                if (f.exists()) out.append("Crash in $name:\n").append(f.readText().take(1500)).append("\n\n")
            } catch (_: Throwable) { /* none */ }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val list = am.getHistoricalProcessExitReasons(c.packageName, 0, 8)
                for (e in list) {
                    val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(e.timestamp))
                    out.append(stamp).append("  ")
                    if (e.processName?.endsWith(":voice") == true) out.append("[natural voice] ")
                    out.append(reason(e.reason))
                    if (!e.description.isNullOrBlank()) out.append(": ").append(e.description)
                    out.append("  (memory ").append(e.pss / 1024).append(" MB)\n")
                    if (e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) nativeCause(e)?.let { out.append("    ").append(it).append('\n') }
                }
            } catch (_: Throwable) { /* not available */ }
        }
        return if (out.length == head) out.append("Nothing recorded yet.").toString() else out.toString()
    }

    private fun version(c: Context): String = try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    /**
     * What a crash in native code says about itself: the system keeps its record (Android 12 and later) in a binary form, of which the readable
     * lines that name a cause or a place in the libraries are taken.
     */
    private fun nativeCause(e: ApplicationExitInfo): String? {
        if (Build.VERSION.SDK_INT < 31) return null
        return try {
            val bytes = e.traceInputStream?.use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val part = ByteArray(16384)
                while (buffer.size() < 400_000) {
                    val n = input.read(part)
                    if (n < 0) break
                    buffer.write(part, 0, n)
                }
                buffer.toByteArray()
            } ?: return null
            causes(bytes).ifEmpty { null }
        } catch (_: Throwable) {
            null
        }
    }

    /** The readable runs in [bytes] that tell something, at most eight of them. */
    internal fun causes(bytes: ByteArray): String = Regex("[ -~]{8,}").findAll(String(bytes, Charsets.ISO_8859_1)).map { it.value.trim() }
        .filter { line -> CLUES.any { it in line } }.map { it.take(300) }.distinct().take(8).joinToString("\n    ")

    private val CLUES = listOf("JNI DETECTED", "NoSuchMethod", "Abort message", "SIGSEGV", "SIGABRT", "SIGILL", "null pointer", "GGML_ASSERT", "sherpa", "llama", "onnx", "Check failed", "bad_alloc")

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
