package com.xart.sh.manager.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.xart.sh.manager.R
import com.xart.sh.manager.core.TelegramThemeFile
import com.xart.sh.manager.core.TelegramThemeParser
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat

/**
 * xArt Sh themes.
 *
 * Built-in presets mirror Telegram Android's bundled themes (Default Dark,
 * Arctic Blue, Black, Blue, Day). [AppTheme.CUSTOM] applies a user-imported
 * Telegram theme file (`.attheme` / `.tdesktop-theme`, parsed by
 * [TelegramThemeParser]) mapped onto the same palette, so imported Telegram
 * themes restyle the whole app: action bars, lists, cards, chat background,
 * message bubbles and text colors.
 */
enum class AppTheme(val labelFa: String, val dark: Boolean) {
    GLASS("شیشه‌ای مایع (تیره)", true),
    TELEGRAM_DARK("تیره تلگرام", true),
    ARCTIC_BLUE("آبی قطبی", true),
    BLACK("مشکی", true),
    BLUE("آبی روشن", false),
    DAY("روز", false),
    CUSTOM("تم تلگرام سفارشی", true);

    companion object {
        fun fromName(name: String?): AppTheme =
            entries.firstOrNull { it.name == name } ?: GLASS
    }
}

data class Palette(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val accent: Color,
    val silver: Color,
    val text: Color,
    val text2: Color,
    val ownBubble: Color,
    val otherBubble: Color,
    val online: Color = Color(0xFF4CD964),
    val danger: Color = Color(0xFFFF5C5C),
    /** Optional themed slots, filled from Telegram theme files when present. */
    val header: Color? = null,
    val chatBg: Color? = null,
    val ownText: Color? = null,
    val otherText: Color? = null,
    val divider: Color? = null,
    val dark: Boolean? = null
)

private val PALETTES: Map<AppTheme, Palette> = mapOf(
    // Telegram "Default Dark": deep blue-black
    AppTheme.TELEGRAM_DARK to Palette(
        bg = Color(0xCC121116), surface = Color(0xE6201E24), surface2 = Color(0xFF2A2730),
        accent = Color(0xFF8A76F9), silver = Color(0xFFCFCFD6),
        text = Color(0xFFFFFFFF), text2 = Color(0xB3FFFFFF),
        ownBubble = Color(0xFF3A3152), otherBubble = Color(0xE629262E),
        danger = Color(0xFFF44336),
        header = Color(0xD9201E24), chatBg = Color(0x99121116),
        ownText = Color.White, otherText = Color.White,
        divider = Color(0x1FFFFFFF),
        dark = true
    ),
    // Telegram "Arctic Blue"
    AppTheme.ARCTIC_BLUE to Palette(
        bg = Color(0xFF242F3D), surface = Color(0xFF2B3A4A), surface2 = Color(0xFF36475A),
        accent = Color(0xFF5AA9E6), silver = Color(0xFFD6E4F0),
        text = Color(0xFFF2F7FC), text2 = Color(0xFF9DB2C8),
        ownBubble = Color(0xFF3D5A80), otherBubble = Color(0xFF2B3A4A),
        dark = true
    ),
    // Telegram "Black" (pure black)
    AppTheme.BLACK to Palette(
        bg = Color(0xFF000000), surface = Color(0xFF0F0F0F), surface2 = Color(0xFF1C1C1E),
        accent = Color(0xFF2AABEE), silver = Color(0xFFC7CEDA),
        text = Color(0xFFEDF1F7), text2 = Color(0xFF8A94A6),
        ownBubble = Color(0xFF2B5278), otherBubble = Color(0xFF1C1C1E),
        dark = true
    ),
    // "Liquid Glass" (iOS-style): always dark; translucent white surfaces
    // float over the gradient-glow backdrop drawn by MainActivity.
    AppTheme.GLASS to Palette(
        bg = Color(0xCC121116), surface = Color(0xE6201E24), surface2 = Color(0xFF2A2730),
        accent = Color(0xFF8A76F9), silver = Color(0xFFCFCFD6),
        text = Color(0xFFFFFFFF), text2 = Color(0xB3FFFFFF),
        ownBubble = Color(0xFF3A3152), otherBubble = Color(0xE629262E),
        danger = Color(0xFFF44336),
        header = Color(0xD9201E24), chatBg = Color(0x99121116),
        ownText = Color.White, otherText = Color.White,
        divider = Color(0x1FFFFFFF),
        dark = true
    ),
    // Telegram "Blue" (light)
    AppTheme.BLUE to Palette(
        bg = Color(0xFFFFFFFF), surface = Color(0xFFF1F1F1), surface2 = Color(0xFFE5E5E5),
        accent = Color(0xFF2AABEE), silver = Color(0xFF5A6B7C),
        text = Color(0xFF14181F), text2 = Color(0xFF7F91A4),
        ownBubble = Color(0xFFEEFFDE), otherBubble = Color(0xFFF1F1F1),
        dark = false
    ),
    // Telegram "Day"
    AppTheme.DAY to Palette(
        bg = Color(0xFFF7F7F7), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFECECEC),
        accent = Color(0xFF2481CC), silver = Color(0xFF5A6B7C),
        text = Color(0xFF14181F), text2 = Color(0xFF7F91A4),
        ownBubble = Color(0xFFEEFFDE), otherBubble = Color(0xFFFFFFFF),
        dark = false
    )
)

/** Built-in palette for [theme] ([AppTheme.CUSTOM] falls back to Telegram Dark). */
fun paletteFor(theme: AppTheme): Palette =
    PALETTES[theme] ?: PALETTES.getValue(AppTheme.GLASS)

/**
 * Maps a parsed Telegram theme file onto the app palette. Keys are the
 * normalized forms (lowercase, underscores removed); both Android
 * `.attheme` keys (`windowBackgroundWhite`, `chat_outBubble`, ...) and
 * Desktop keys (`windowBg`, `msgOutBg`, ...) are accepted. Missing keys
 * fall back to a Telegram dark/light base preset chosen by the luminance
 * of the theme's background color.
 */
fun TelegramThemeFile.toPalette(): Palette {
    val bgArgb = color("background", "backgroundcolor", "windowbg", "windowbackgroundwhite")
    val dark = (bgArgb?.let { TelegramThemeParser.luminance(it) } ?: 0.0) < 0.45
    val base = if (dark) paletteFor(AppTheme.TELEGRAM_DARK) else paletteFor(AppTheme.DAY)

    fun c(argb: Long?): Color? = argb?.let { Color(it.toInt()) }

    return base.copy(
        bg = c(color("background", "backgroundcolor", "windowbg")) ?: base.bg,
        surface = c(
            color("windowbackgroundwhite", "dialogbackground", "boxbackground", "mainmenubg")
        ) ?: base.surface,
        surface2 = c(
            color("windowbackgroundwhiteblueheader", "separators", "boxdivider")
        ) ?: base.surface2,
        accent = c(
            color(
                "windowbackgroundwhitebluetext", "accent", "accentbg",
                "playerprogress", "windowactive", "switchtrackbluechecked"
            )
        ) ?: base.accent,
        text = c(
            color(
                "windowbackgroundwhiteblacktext", "dialogtextblack",
                "textfg", "windowfg", "chatsname"
            )
        ) ?: base.text,
        text2 = c(
            color(
                "windowbackgroundwhitegraytext", "dialogtextgray",
                "textfgmuted", "windowfgdim", "chatsmessage", "chatsdate"
            )
        ) ?: base.text2,
        ownBubble = c(
            color("chatoutbubble", "chatoutbubblegradient1", "chatoutbubblegradient2", "msgoutbg")
        ) ?: base.ownBubble,
        otherBubble = c(color("chatinbubble", "msginbg")) ?: base.otherBubble,
        danger = c(color("dialogtextmistake", "textfgmistake", "red")) ?: base.danger,
        header = c(
            color("actionbardefault", "titlebgactive", "titlebg", "mainmenubg")
        ),
        chatBg = c(color("backgroundcolor", "chatbackground", "background", "windowbg")),
        ownText = c(color("chatoutbubbletext", "chatouttext", "msgoutfg")),
        otherText = c(color("chatinbubbletext", "chatintext", "msginfg")),
        divider = c(color("divider", "windowbackgroundwhiteshadow", "boxdivider", "shadowfg")),
        dark = dark
    )
}

/**
 * Global palette holder. Screens read [XArtColors] directly (Telegram-style
 * global theme access); [XArtTheme] swaps the palette on theme change.
 * Fields not set by the active palette fall back to sensible defaults so
 * built-in presets and imported themes share one code path.
 */
object XArtColors {
    var Bg: Color = PALETTES.getValue(AppTheme.GLASS).bg
    var Surface: Color = PALETTES.getValue(AppTheme.GLASS).surface
    var Surface2: Color = PALETTES.getValue(AppTheme.GLASS).surface2
    var Accent: Color = PALETTES.getValue(AppTheme.GLASS).accent
    var Silver: Color = PALETTES.getValue(AppTheme.GLASS).silver
    var Text: Color = PALETTES.getValue(AppTheme.GLASS).text
    var Text2: Color = PALETTES.getValue(AppTheme.GLASS).text2
    var OwnBubble: Color = PALETTES.getValue(AppTheme.GLASS).ownBubble
    var OtherBubble: Color = PALETTES.getValue(AppTheme.GLASS).otherBubble
    var Online: Color = Color(0xFF4CD964)
    var Danger: Color = Color(0xFFFF5C5C)
    var Header: Color = Bg
    var ChatBg: Color = Bg
    var OwnText: Color = Text
    var OtherText: Color = Text
    var Divider: Color = Surface2

    fun apply(theme: AppTheme, custom: Palette? = null) {
        val p = custom ?: paletteFor(theme)
        Bg = p.bg; Surface = p.surface; Surface2 = p.surface2; Accent = p.accent
        Silver = p.silver; Text = p.text; Text2 = p.text2
        OwnBubble = p.ownBubble; OtherBubble = p.otherBubble
        Online = p.online; Danger = p.danger
        Header = p.header ?: p.surface
        ChatBg = p.chatBg ?: p.bg
        OwnText = p.ownText ?: p.text
        OtherText = p.otherText ?: p.text
        Divider = p.divider ?: p.surface2
    }

    /** Whether the currently applied palette is a dark one. */
    fun isDark(theme: AppTheme, custom: Palette?): Boolean =
        (custom ?: paletteFor(theme)).dark ?: theme.dark
}

@Composable
fun XArtTheme(theme: AppTheme, custom: Palette? = null, content: @Composable () -> Unit) {
    XArtColors.apply(theme, custom)
    val dark = XArtColors.isDark(theme, custom)
    // System bars are transparent and edge-to-edge: keep clock/icons and
    // the gesture bar readable by matching their appearance to the
    // active palette's lightness (dark icons on light themes and back).
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    val scheme = if (dark) {
        darkColorScheme(
            primary = XArtColors.Accent,
            onPrimary = Color.White,
            background = XArtColors.Bg,
            onBackground = XArtColors.Text,
            surface = XArtColors.Surface,
            onSurface = XArtColors.Text,
            surfaceVariant = XArtColors.Surface2,
            surfaceContainer = XArtColors.Surface,
            surfaceContainerLow = XArtColors.Surface,
            surfaceContainerHigh = XArtColors.Surface2,
            surfaceContainerHighest = XArtColors.Surface2,
            surfaceContainerLowest = XArtColors.Surface,
            surfaceBright = XArtColors.Surface,
            surfaceDim = XArtColors.Bg,
            onSurfaceVariant = XArtColors.Text2,
            outline = XArtColors.Divider,
            error = XArtColors.Danger
        )
    } else {
        lightColorScheme(
            primary = XArtColors.Accent,
            onPrimary = Color.White,
            background = XArtColors.Bg,
            onBackground = XArtColors.Text,
            surface = XArtColors.Surface,
            onSurface = XArtColors.Text,
            surfaceVariant = XArtColors.Surface2,
            surfaceContainer = XArtColors.Surface,
            surfaceContainerLow = XArtColors.Surface,
            surfaceContainerHigh = XArtColors.Surface2,
            surfaceContainerHighest = XArtColors.Surface2,
            surfaceContainerLowest = XArtColors.Surface,
            surfaceBright = XArtColors.Surface,
            surfaceDim = XArtColors.Bg,
            onSurfaceVariant = XArtColors.Text2,
            outline = XArtColors.Divider,
            error = XArtColors.Danger
        )
    }
    // Telegram titles/buttons use Roboto Medium (official font file bundled
    // from the Telegram Android source tree); body text stays system Roboto.
    val tgMedium = FontFamily(Font(R.font.roboto_medium))
    val baseTypography = androidx.compose.material3.Typography()
    val typography = baseTypography.copy(
        titleMedium = baseTypography.titleMedium.copy(fontFamily = tgMedium),
        titleLarge = baseTypography.titleLarge.copy(fontFamily = tgMedium),
        labelLarge = baseTypography.labelLarge.copy(fontFamily = tgMedium),
        headlineSmall = baseTypography.headlineSmall.copy(fontFamily = tgMedium)
    )
    MaterialTheme(
        colorScheme = scheme,
        typography = typography,
        shapes = MaterialTheme.shapes.copy(
            medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(26.dp)
        ),
        content = { key(theme, custom, dark) { content() } }
    )
}
