package org.thunderdog.challegram.unsorted

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * xArt Sh 1.11 — start-up crash recorder.
 *
 * Telegram X's own crash handling (`CrashManager`) only becomes active inside
 * `AppState.initApplicationImpl()`, i.e. very late. Anything that throws in
 * `BaseApplication.onCreate()` — before that point — leaves no trace that a
 * user can read without `adb logcat`.
 *
 * This object is installed as the VERY FIRST statement of
 * `BaseApplication.onCreate()` and does two things:
 *
 *  1. writes every recorded start-up failure to a plain text file the user can
 *     open from the file manager:
 *       Android/data/<package>/files/logs/xart-startup-crash.txt
 *     and, as a fallback, to the internal `files/logs/xart-startup-crash.txt`;
 *  2. chains a `Thread.UncaughtExceptionHandler` in front of the existing one,
 *     so even an exception nobody caught is written to that file before the
 *     process dies.
 *
 * It NEVER swallows a fatal exception: the previous handler is always invoked
 * afterwards, so behaviour is unchanged apart from the evidence trail.
 *
 * Recording must itself never throw — a failure to log is not a crash.
 */
object StartupCrashLogger {

  const val FILE_NAME = "xart-startup-crash.txt"
  private const val TAG = "xart-startup"

  @Volatile private var appContext: Context? = null
  @Volatile private var installed = false

  /** Idempotent; safe to call from Application.onCreate / any service. */
  @JvmStatic
  @Synchronized
  fun install(context: Context) {
    appContext = context.applicationContext
    if (installed) return
    installed = true
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
      record(thread, "uncaught", error)
      previous?.uncaughtException(thread, error)
    }
  }

  /** Records a non-fatal start-up problem (stage + throwable). Never throws. */
  @JvmStatic
  @JvmOverloads
  fun record(stage: String, error: Throwable? = null) {
    val thread = Thread.currentThread()
    val text = buildString {
      append("---- xArt Sh start-up failure ----\n")
      append("time: ").append(formatTime()).append('\n')
      append("stage: ").append(stage).append('\n')
      append("thread: ").append(thread.name)
      if (thread === android.os.Looper.getMainLooper().thread) append(" (main)")
      append('\n')
      if (error != null) {
        append("error: ").append(error.javaClass.name).append(": ").append(error.message ?: "").append('\n')
        append(stackTrace(error))
      } else {
        append("error: (no throwable provided)\n")
      }
      append('\n')
    }
    try {
      android.util.Log.e(TAG, "start-up failure at stage [$stage]: ${error?.message ?: ""}", error)
    } catch (_: Throwable) {}
    write(text)
  }

  /**
   * Appends a one-line milestone to `xart-startup-trace.txt`. Cheap, never
   * throws, and tells us which start-up stage was reached if the next report
   * is a hard crash with no exception text.
   */
  @JvmStatic
  fun stage(name: String) {
    val context = appContext ?: return
    val line = formatTime() + "  " + name + "\n"
    try {
      val file = File(File(context.filesDir, "logs"), "xart-startup-trace.txt")
      val parent = file.parentFile
      if (parent != null && !parent.exists()) parent.mkdirs()
      val append = !(file.exists() && file.length() > 64 * 1024)
      FileOutputStream(file, append).use { it.write(line.toByteArray(Charsets.UTF_8)) }
    } catch (_: Throwable) {
    }
  }

  /** Records an uncaught exception with the thread it happened on. */
  @JvmStatic
  fun record(thread: Thread, stage: String, error: Throwable) {
    record("$stage on thread ${thread.name}", error)
  }

  private fun formatTime(): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())

  private fun stackTrace(error: Throwable): String {
    val sw = StringWriter()
    PrintWriter(sw).use { pw -> error.printStackTrace(pw) }
    // Unwrap the "Caused by" chain explicitly: Android truncates deep traces.
    val extra = StringBuilder()
    var cause = error.cause
    var depth = 0
    while (cause != null && depth < 8) {
      extra.append("cause[").append(depth).append("]: ")
        .append(cause.javaClass.name).append(": ").append(cause.message ?: "").append('\n')
      cause = cause.cause
      depth++
    }
    return sw.toString() + extra
  }

  /** Writes to every reachable location; never throws. */
  private fun write(text: String) {
    val context = appContext ?: return
    val targets = ArrayList<File>(3)
    try {
      context.getExternalFilesDir(null)?.let { targets.add(File(File(it, "logs"), FILE_NAME)) }
    } catch (_: Throwable) {}
    try {
      targets.add(File(File(context.filesDir, "logs"), FILE_NAME))
    } catch (_: Throwable) {}
    try {
      val pkg = context.applicationInfo?.packageName
      if (!pkg.isNullOrEmpty()) {
        targets.add(File("/sdcard/Android/data/$pkg/files/logs/$FILE_NAME"))
      }
    } catch (_: Throwable) {}

    for (file in targets) {
      try {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        // Truncate when the file gets big, so the newest failure is always readable.
        val append = !(file.exists() && file.length() > 256 * 1024)
        FileOutputStream(file, append).use { stream ->
          stream.write(text.toByteArray(Charsets.UTF_8))
        }
      } catch (_: Throwable) {
        // Try the next target; logging must never become a second crash.
      }
    }
  }

  /** Absolute paths of every file we write to, for the in-app crash screen. */
  @JvmStatic
  fun files(context: Context): List<String> {
    val out = ArrayList<String>()
    try {
      context.getExternalFilesDir(null)?.let {
        out.add(File(File(it, "logs"), FILE_NAME).absolutePath)
      }
    } catch (_: Throwable) {}
    try {
      out.add(File(File(context.filesDir, "logs"), FILE_NAME).absolutePath)
    } catch (_: Throwable) {}
    return out
  }
}
