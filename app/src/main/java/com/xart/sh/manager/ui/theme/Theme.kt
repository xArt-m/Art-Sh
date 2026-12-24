package com.xart.sh.manager.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * xArt Sh themes — Telegram-style presets.
 *
 * Telegram Android ships built-in themes (Default Dark, Arctic Blue,
 * Black, Blue, Day). The same presets are provided here with matching
 * palettes so the app feels like Telegram, while branding stays xArt Sh.
 * Custom .attheme file import is future work (see KNOWN_ISSUES.md).
 */
enum class AppTheme(val labelFa: String, val dark: Boolean) {
    TELEGRAM_DARK("تیره تلگرام", true),
    ARCTIC_BLUE("آبی قطبی", true),
    BLACK("مشکی", true),
    BLUE("آبی روشن", false),
    DAY("روز", false);

    companion object {
        fun fromName(name: String?): AppTheme =
            entries.firstOrNull { it.name == name } ?: TELEGRAM_DARK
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
    val danger: Color = Color(0xFFFF5C5C)
)

private val PALETTES: Map<AppTheme, Palette> = mapOf(
    // Telegram "Default Dark": deep blue-black
    AppTheme.TELEGRAM_DARK to Palette(
        bg = Color(0xFF0E1621), surface = Color(0xFF17212B), surface2 = Color(0xFF242F3D),
        accent = Color(0xFF2AABEE), silver = Color(0xFFC7CEDA),
        text = Color(0xFFEDF1F7), text2 = Color(0xFF7F91A4),
        ownBubble = Color(0xFF2B5278), otherBubble = Color(0xFF182533)
    ),
    // Telegram "Arctic Blue"
    AppTheme.ARCTIC_BLUE to Palette(
        bg = Color(0xFF242F3D), surface = Color(0xFF2B3A4A), surface2 = Color(0xFF36475A),
        accent = Color(0xFF5AA9E6), silver = Color(0xFFD6E4F0),
        text = Color(0xFFF2F7FC), text2 = Color(0xFF9DB2C8),
        ownBubble = Color(0xFF3D5A80), otherBubble = Color(0xFF2B3A4A)
    ),
    // Telegram "Black" (pure black)
    AppTheme.BLACK to Palette(
        bg = Color(0xFF000000), surface = Color(0xFF0F0F0F), surface2 = Color(0xFF1C1C1E),
        accent = Color(0xFF2AABEE), silver = Color(0xFFC7CEDA),
        text = Color(0xFFEDF1F7), text2 = Color(0xFF8A94A6),
        ownBubble = Color(0xFF2B5278), otherBubble = Color(0xFF1C1C1E)
    ),
    // Telegram "Blue" (light)
    AppTheme.BLUE to Palette(
        bg = Color(0xFFFFFFFF), surface = Color(0xFFF1F1F1), surface2 = Color(0xFFE5E5E5),
        accent = Color(0xFF2AABEE), silver = Color(0xFF5A6B7C),
        text = Color(0xFF14181F), text2 = Color(0xFF7F91A4),
        ownBubble = Color(0xFFEEFFDE), otherBubble = Color(0xFFF1F1F1)
    ),
    // Telegram "Day"
    AppTheme.DAY to Palette(
        bg = Color(0xFFF7F7F7), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFECECEC),
        accent = Color(0xFF2481CC), silver = Color(0xFF5A6B7C),
        text = Color(0xFF14181F), text2 = Color(0xFF7F91A4),
        ownBubble = Color(0xFFEEFFDE), otherBubble = Color(0xFFFFFFFF)
    )
)

/**
 * Global palette holder. Screens read [XArtColors] directly (Telegram-style
 * global theme access); [XArtTheme] swaps the palette on theme change.
 */
object XArtColors {
    var Bg: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).bg
    var Surface: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).surface
    var Surface2: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).surface2
    var Accent: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).accent
    var Silver: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).silver
    var Text: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).text
    var Text2: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).text2
    var OwnBubble: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).ownBubble
    var OtherBubble: Color = PALETTES.getValue(AppTheme.TELEGRAM_DARK).otherBubble
    var Online: Color = Color(0xFF4CD964)
    var Danger: Color = Color(0xFFFF5C5C)

    fun apply(theme: AppTheme) {
        val p = PALETTES.getValue(theme)
        Bg = p.bg; Surface = p.surface; Surface2 = p.surface2; Accent = p.accent
        Silver = p.silver; Text = p.text; Text2 = p.text2
        OwnBubble = p.ownBubble; OtherBubble = p.otherBubble
        Online = p.online; Danger = p.danger
    }
}

@Composable
fun XArtTheme(theme: AppTheme, content: @Composable () -> Unit) {
    XArtColors.apply(theme)
    val scheme = if (theme.dark) {
        darkColorScheme(
            primary = XArtColors.Accent,
            onPrimary = Color.White,
            background = XArtColors.Bg,
            onBackground = XArtColors.Text,
            surface = XArtColors.Surface,
            onSurface = XArtColors.Text,
            surfaceVariant = XArtColors.Surface2,
            onSurfaceVariant = XArtColors.Text2,
            error = XArtColors.Danger
        )
    } else {
        lightColorScheme(
            primary = XArtColors.Accent,
            background = XArtColors.Bg,
            surface = XArtColors.Surface,
            onSurface = XArtColors.Text,
            surfaceVariant = XArtColors.Surface2,
            onSurfaceVariant = XArtColors.Text2,
            error = XArtColors.Danger
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        shapes = MaterialTheme.shapes.copy(
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp)
        ),
        content = content
    )
}
