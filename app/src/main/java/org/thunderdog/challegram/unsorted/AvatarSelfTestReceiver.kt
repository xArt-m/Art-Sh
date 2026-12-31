package org.thunderdog.challegram.unsorted

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.thunderdog.challegram.BuildConfig

/**
 * xArt Sh 1.11 — debug-only entry point for [AvatarSelfTest].
 *
 * Enabled only in debug builds (`android:enabled="${debugReceiverEnabled}"` in
 * the manifest) and triggered by the CI acceptance script:
 *   adb shell am broadcast -a sh.xart.avatarselftest
 * It never runs on its own and never affects the production start-up path.
 */
class AvatarSelfTestReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    if (!BuildConfig.DEBUG) return
    AvatarSelfTest.run()
  }
}
