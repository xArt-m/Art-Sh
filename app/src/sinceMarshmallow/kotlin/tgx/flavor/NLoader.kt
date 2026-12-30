@file:JvmName("NLoader")

package tgx.flavor

import androidx.tracing.trace
import org.thunderdog.challegram.BuildConfig
import org.thunderdog.challegram.N


fun collectLog(): String = ""

@Synchronized
fun loadLibraries() {
  // xArt Sh 1.11: Telegram X native libraries (c++_shared, cryptox, sslx, tdjni,
  // leveldbjni, tgcallsjni, tgxjni) are not bundled in this build (TGX_NATIVE_AUDIT.md).
  // Nothing is loaded; the preference store is pure Java (me.vkryl.leveldb.NativeBridge).
  trace("setup") {
    N.setupLibraries()
  }
}
