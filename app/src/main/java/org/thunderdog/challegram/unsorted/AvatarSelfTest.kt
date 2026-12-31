@file:JvmName("AvatarSelfTest")

package org.thunderdog.challegram.unsorted

import android.util.Log
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.BuildConfig
import org.thunderdog.challegram.loader.AvatarPhotoPolicy
import org.thunderdog.challegram.loader.ImageFileLocal

/**
 * xArt Sh 1.11 — on-device self-test for the chat-list avatar crash.
 *
 * The crash was:
 *   NullPointerException: Attempt to get length of null array
 *     at ImageFileLocal.<init>(ImageFileLocal.java:52)
 *   because ShadSlot fabricated `TdApi.Minithumbnail(0, 0, null)` for every chat.
 *
 * This runs the SAME constructors the chat list adapter runs (ImageFileLocal on
 * every minithumbnail state + AvatarPhotoPolicy on every photo state) on a real
 * Android runtime, and writes one PASS/FAIL line per scenario to logcat (`xart-avatar`)
 * and to files/logs/xart-avatar-selftest.txt. It is compiled into every build but
 * invoked ONLY from the CI acceptance script via a broadcast — it is not part of
 * the production start-up path.
 */
object AvatarSelfTest {

  private const val TAG = "xart-avatar"
  private const val FILE_NAME = "xart-avatar-selftest.txt"

  private fun file(path: String): TdApi.File = TdApi.File(
    0, 0, 0,
    TdApi.LocalFile(path, false, false, false, false, 0, 0, 0),
    TdApi.RemoteFile("", "", false, false, 0)
  )

  private fun remote(size: Long): TdApi.File = TdApi.File(
    7, size, size,
    TdApi.LocalFile("", true, false, false, false, 0, 0, 0),
    TdApi.RemoteFile("https://cdn.example/a.jpg", "", false, false, size)
  )

  private fun info(small: TdApi.File?, big: TdApi.File?, mini: TdApi.Minithumbnail?) =
    TdApi.ChatPhotoInfo(small, big, mini, false, false)

  /** Runs every scenario; returns the report text (also written to disk/logcat). Never throws. */
  @JvmStatic
  fun run(): String {
    val lines = ArrayList<String>()
    var failed = 0
    fun check(name: String, block: () -> Boolean) {
      try {
        val ok = block()
        if (!ok) failed++
        lines.add((if (ok) "PASS " else "FAIL ") + name)
      } catch (t: Throwable) {
        failed++
        lines.add("FAIL " + name + " threw " + t.javaClass.name + ": " + (t.message ?: ""))
        StartupCrashLogger.record("AvatarSelfTest: $name", t)
      }
    }

    // -- the exact crash inputs --------------------------------------------
    check("minithumbnail(null data) does not throw and is empty") {
      val f = ImageFileLocal(TdApi.Minithumbnail(0, 0, null))
      f.isEmpty && f.bytes == null
    }
    check("minithumbnail(empty data) does not throw and is empty") {
      val f = ImageFileLocal(TdApi.Minithumbnail(0, 0, ByteArray(0)))
      f.isEmpty && f.bytes == null
    }
    check("minithumbnail(null object) does not throw") {
      ImageFileLocal(null as TdApi.Minithumbnail?).isEmpty
    }
    check("null byte[] does not throw") {
      ImageFileLocal(null as ByteArray?, false).isEmpty
    }
    check("valid JPEG bytes are kept") {
      val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
      val f = ImageFileLocal(bytes, false)
      !f.isEmpty && f.bytes != null && f.bytes!!.size == bytes.size && f.path.isNotEmpty()
    }

    // -- the photo/placeholder decision -------------------------------------
    check("fabricated photo (empty files + null mini) is NOT a photo") {
      !AvatarPhotoPolicy.hasPhotoFile(info(file(""), file(""), TdApi.Minithumbnail(0, 0, null)))
    }
    check("chat without photo -> placeholder") {
      !AvatarPhotoPolicy.hasPhotoFile(null as TdApi.ChatPhotoInfo?)
    }
    check("remote-only photo IS a photo") {
      AvatarPhotoPolicy.hasPhotoFile(info(remote(1024), null, null))
    }
    check("minibytes-only photo IS a photo") {
      AvatarPhotoPolicy.hasPhotoFile(info(file(""), file(""), TdApi.Minithumbnail(20, 20, byteArrayOf(1, 2, 3))))
    }
    check("many chats with mixed photo states do not throw") {
      // The same five states as AvatarPhotoPolicyTest.mixedChatListStatesDoNotThrowOrDropRealPhotos:
      // fabricated(null mini) / real remote / no photo / fake with empty mini / mini-bytes only.
      val states = arrayOf(
        info(file(""), file(""), TdApi.Minithumbnail(0, 0, null)),
        info(remote(2048), null, null),
        null,
        info(null, null, TdApi.Minithumbnail(1, 1, ByteArray(0))),
        info(null, null, TdApi.Minithumbnail(1, 1, byteArrayOf(9)))
      )
      var localLoadable = 0   // minithumbnail with real bytes -> ImageFileLocal is usable
      var usablePhoto = 0     // AvatarPhotoPolicy.hasPhotoFile -> a real photo is shown
      for (s in states) {
        // Construct the ImageFileLocal exactly the way AvatarReceiver.loadMinithumbnail does.
        s?.minithumbnail?.let { m ->
          val local = ImageFileLocal(m)
          if (!local.isEmpty) localLoadable++
        }
        if (AvatarPhotoPolicy.hasPhotoFile(s)) usablePhoto++
      }
      localLoadable == 1 && usablePhoto == 2
    }

    val header = "xArt Sh avatar self-test (build ${BuildConfig.VERSION_NAME}, debug=${BuildConfig.DEBUG})\n"
    val report = header + lines.joinToString("\n") + "\nresult: " + (lines.size - failed) + "/" + lines.size + " passed\n"
    try {
      Log.i(TAG, report)
    } catch (_: Throwable) {}
    try {
      val ctx = AppContext.get()
      val dir = java.io.File(ctx.filesDir, "logs").apply { mkdirs() }
      java.io.File(dir, FILE_NAME).writeText(report)
    } catch (_: Throwable) {}
    return report
  }
}
