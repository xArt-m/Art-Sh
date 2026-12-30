@file:JvmName("NLoader")

package tgx.flavor

import android.os.SystemClock
import androidx.tracing.trace
import com.getkeepsafe.relinker.ReLinker
import com.getkeepsafe.relinker.ReLinkerInstance
import org.thunderdog.challegram.BuildConfig
import org.thunderdog.challegram.N
import org.thunderdog.challegram.unsorted.AppContext

private val lock = Any()
private var messages: MutableList<String>? = null

fun collectLog(): String? {
  synchronized(lock) {
    return messages?.joinToString(
      "\n",
      "==== ReLinker ====\n",
      "\n==== ReLinker END ====\n"
    )?.also {
      messages = null
    }
  }
}

@Synchronized
fun loadLibraries() {
  // xArt Sh 1.11: no Telegram X native libraries are bundled in this build
  // (see docs/TGX_NATIVE_AUDIT.md); preference store is pure Java.
  N.setupLibraries()
}