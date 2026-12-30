package com.xart.sh.manager.tgx

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat
import com.xart.sh.manager.ui.theme.XArtColors

/**
 * Telegram X visual identity for xArt Sh.
 *
 * Exact Telegram X Night / Day flat color system (no gradients, no glass):
 *  - Dark: #17212B chat background, #0E1621 sidebar/header, #2B5278 out bubble,
 *          #182533 in bubble, #2AABEE accent.
 *  - Light: #FFFFFF background, #517DA2 header, #EEFFDE out bubble,
 *           #3390EC accent.
 * An imported Telegram `.attheme` palette still overrides these slots when the
 * user selects AppTheme.CUSTOM; Dark/Light/System select the matching TGX base.
 */
data class TgxPalette(
    val dark: Boolean,
    val bg: Color,
    val header: Color,
    val sidebar: Color,
    val sidebarSelected: Color,
    val surface: Color,
    val input: Color,
    val divider: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val ownBubble: Color,
    val otherBubble: Color,
    val ownText: Color,
    val otherText: Color,
    val unreadBadge: Color,
    val online: Color,
    val danger: Color,
    val fab: Color
)

val TgxDark = TgxPalette(
    dark = true,
    bg = Color(0xFF17212B),
    header = Color(0xFF17212B),
    sidebar = Color(0xFF0E1621),
    sidebarSelected = Color(0xFF2B5278),
    surface = Color(0xFF182533),
    input = Color(0xFF182533),
    divider = Color(0xFF202B36),
    text = Color(0xFFFFFFFF),
    muted = Color(0xFF8A9AA9),
    accent = Color(0xFF2AABEE),
    ownBubble = Color(0xFF2B5278),
    otherBubble = Color(0xFF182533),
    ownText = Color(0xFFFFFFFF),
    otherText = Color(0xFFFFFFFF),
    unreadBadge = Color(0xFF2AABEE),
    online = Color(0xFF4CD964),
    danger = Color(0xFFFF5C5C),
    fab = Color(0xFF2AABEE)
)

val TgxLight = TgxPalette(
    dark = false,
    bg = Color(0xFFFFFFFF),
    header = Color(0xFFFFFFFF),
    sidebar = Color(0xFFFFFFFF),
    sidebarSelected = Color(0xFFE3F1FD),
    surface = Color(0xFFF4F4F4),
    input = Color(0xFFF4F4F4),
    divider = Color(0xFFE6E6E6),
    text = Color(0xFF111111),
    muted = Color(0xFF707579),
    accent = Color(0xFF3390EC),
    ownBubble = Color(0xFFEEFFDE),
    otherBubble = Color(0xFFFFFFFF),
    ownText = Color(0xFF111111),
    otherText = Color(0xFF111111),
    unreadBadge = Color(0xFF3390EC),
    online = Color(0xFF4CD964),
    danger = Color(0xFFE53935),
    fab = Color(0xFF3390EC)
)

/** Global Telegram X palette read by all `tgx/` screens. */
object Tgx {
    var colors: TgxPalette = TgxDark
        private set

    fun apply(palette: TgxPalette) {
        colors = palette
        // Keep legacy shared components (e.g. LoginFlowDialog / TgIcon helpers)
        // consistent with the active Telegram X palette.
        XArtColors.applyLegacy(palette)
    }
}

private fun XArtColors.applyLegacy(palette: TgxPalette) {
    XArtColors.Bg = palette.bg
    XArtColors.Surface = palette.surface
    XArtColors.Surface2 = palette.input
    XArtColors.Accent = palette.accent
    XArtColors.Text = palette.text
    XArtColors.Text2 = palette.muted
    XArtColors.OwnBubble = palette.ownBubble
    XArtColors.OtherBubble = palette.otherBubble
    XArtColors.Danger = palette.danger
    XArtColors.Header = palette.header
    XArtColors.ChatBg = palette.bg
    XArtColors.OwnText = palette.ownText
    XArtColors.OtherText = palette.otherText
    XArtColors.Divider = palette.divider
    XArtColors.Online = palette.online
}

@Composable
fun TgxTheme(palette: TgxPalette, content: @Composable () -> Unit) {
    Tgx.apply(palette)
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !palette.dark
            isAppearanceLightNavigationBars = !palette.dark
        }
    }
    val scheme = if (palette.dark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
            surfaceVariant = palette.input,
            onSurfaceVariant = palette.muted,
            outline = palette.divider,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
            surfaceVariant = palette.input,
            onSurfaceVariant = palette.muted,
            outline = palette.divider,
            error = palette.danger
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
