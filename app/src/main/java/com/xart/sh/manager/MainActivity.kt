package com.xart.sh.manager

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import com.xart.sh.manager.core.TelegramThemeParser
import com.xart.sh.manager.tgx.TgxApp
import com.xart.sh.manager.tgx.TgxDark
import com.xart.sh.manager.tgx.TgxLight
import com.xart.sh.manager.tgx.TgxPalette
import com.xart.sh.manager.tgx.TgxTheme
import com.xart.sh.manager.ui.theme.AppTheme
import com.xart.sh.manager.ui.theme.Palette
import com.xart.sh.manager.ui.theme.toPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Single-activity xArt Sh host (v1.10).
 *
 * The runtime UI is the Telegram X shell ([TgxApp]); messaging, accounts,
 * contacts and notifications all come from the existing Shad engine.
 * Edge-to-edge is enabled and each screen pads itself with the real window
 * insets, so there is no coloured system bar.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        // Notification deep link: xartsh://chat/{accountId}/{chatGuid}
        val deepChatId = intent?.data?.let { uri ->
            val parts = uri.pathSegments
            if (parts.size >= 2) "${parts[0]}:${parts[1]}" else null
        }
        setContent {
            val app = applicationContext as XArtApp
            val prefs = app.container.prefs
            val themeMode by prefs.themeMode.collectAsState(initial = "SYSTEM")
            val storedTheme by prefs.theme.collectAsState(initial = AppTheme.TELEGRAM_DARK)
            val customVersion by prefs.customThemeVersion.collectAsState(initial = 0L)
            val customName by prefs.customThemeName.collectAsState(initial = null)
            val systemDark = isSystemInDarkTheme()
            val scope = rememberCoroutineScope()

            // Imported Telegram `.attheme` palettes are honored as a dark color
            // palette only; layout/UX stays Telegram X.
            val customPalette by produceState<Palette?>(initialValue = null, storedTheme, customVersion) {
                value = withContext(Dispatchers.IO) {
                    if (storedTheme == AppTheme.CUSTOM) {
                        prefs.loadCustomThemeBytes()?.let { bytes ->
                            TelegramThemeParser.parse(bytes, customName ?: "theme.attheme")?.toPalette()
                        }
                    } else null
                }
            }

            val dark = when {
                storedTheme == AppTheme.CUSTOM -> true
                themeMode == "LIGHT" -> false
                themeMode == "DARK" -> true
                else -> systemDark
            }
            val base = if (dark) TgxDark else TgxLight
            val palette: TgxPalette = customPalette?.let { p ->
                TgxPalette(
                    dark = true,
                    bg = p.bg,
                    header = p.header ?: p.surface,
                    sidebar = p.surface,
                    sidebarSelected = p.accent.copy(alpha = 0.25f),
                    surface = p.surface,
                    input = p.surface2,
                    divider = p.divider ?: p.surface2,
                    text = p.text,
                    muted = p.text2,
                    accent = p.accent,
                    ownBubble = p.ownBubble,
                    otherBubble = p.otherBubble,
                    ownText = p.ownText ?: Color.White,
                    otherText = p.otherText ?: Color.White,
                    unreadBadge = p.accent,
                    online = p.online,
                    danger = p.danger,
                    fab = p.accent
                )
            } ?: base

            TgxTheme(palette) {
                TgxApp(
                    palette = palette,
                    deepChatId = deepChatId,
                    onToggleTheme = {
                        scope.launch {
                            val next = if (dark) "LIGHT" else "DARK"
                            prefs.setThemeMode(next)
                            prefs.setTheme(if (next == "LIGHT") AppTheme.DAY else AppTheme.TELEGRAM_DARK)
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}
