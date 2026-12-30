package com.xart.sh.manager.core

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Parsed Telegram theme file.
 *
 * [colors] maps *normalized* keys to ARGB values (0xAARRGGBB as Long).
 * Normalization: strip leading `key_`, lowercase, remove underscores
 * (e.g. `chat_inBubble` -> `chatinbubble`, `key_windowBackgroundWhite`
 * -> `windowbackgroundwhite`), so Android `.attheme` keys and Desktop
 * `colors.tdesktop-theme` keys can both be matched by the mapper.
 *
 * [values] keeps every other raw value (sizes, booleans, strings).
 */
data class TelegramThemeFile(
    val name: String,
    val colors: Map<String, Long>,
    val values: Map<String, String> = emptyMap(),
    val wallpaperHint: String? = null,
    val fromDesktopZip: Boolean = false
) {
    fun color(vararg keys: String): Long? {
        for (k in keys) colors[k.normalizeKey()]?.let { return it }
        return null
    }
}

fun String.normalizeKey(): String =
    trim().removePrefix("key_").lowercase().replace("_", "").replace("-", "")

/**
 * Parser for Telegram theme files:
 *  - Android `.attheme`: plain text, `key=value` lines (comments `//...`).
 *  - Desktop `.tdesktop-theme`: ZIP containing `colors.tdesktop-theme`
 *    with `key: value;` lines. Only the color table is extracted;
 *    bundled wallpaper images are not applied (see KNOWN_ISSUES.md).
 *
 * Color values accepted: `0xAARRGGBB`, `0xRRGGBB`, `#RRGGBB`, `#AARRGGBB`,
 * signed/unsigned decimal ints (Telegram writes ARGB as signed ints).
 */
object TelegramThemeParser {

    fun parse(bytes: ByteArray, displayName: String): TelegramThemeFile? {
        if (bytes.isEmpty()) return null
        if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            return parseDesktopZip(bytes, displayName)
        }
        val text = bytes.toString(Charsets.UTF_8)
        val parsed = parseText(text, displayName)
        return if (parsed.colors.isEmpty() && parsed.values.isEmpty()) null else parsed
    }

    private fun parseDesktopZip(bytes: ByteArray, displayName: String): TelegramThemeFile? {
        return try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name.equals("colors.tdesktop-theme", ignoreCase = true)) {
                        val text = zip.readBytes().toString(Charsets.UTF_8)
                        return parseText(text, displayName, fromDesktopZip = true)
                    }
                    entry = zip.nextEntry
                }
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    fun parseText(
        text: String,
        displayName: String,
        fromDesktopZip: Boolean = false
    ): TelegramThemeFile {
        val colors = LinkedHashMap<String, Long>()
        val values = LinkedHashMap<String, String>()
        var name: String? = null
        var wallpaper: String? = null

        for (rawLine in text.lineSequence()) {
            var line = rawLine.trim().removePrefix("﻿")
            if (line.isEmpty() || line.startsWith("//") || line.startsWith("/*")) continue
            // Strip trailing inline comment (" // ...") for safety.
            val commentAt = line.indexOf(" //")
            if (commentAt > 0) line = line.substring(0, commentAt).trim()
            if (line.endsWith(";")) line = line.dropLast(1).trim()

            val sepEq = line.indexOf('=')
            val sepColon = line.indexOf(':')
            val sep = when {
                sepEq >= 0 && sepColon >= 0 -> minOf(sepEq, sepColon)
                sepEq >= 0 -> sepEq
                else -> sepColon
            }
            if (sep <= 0) continue
            val key = line.substring(0, sep).trim().normalizeKey()
            val value = line.substring(sep + 1).trim().trim('"', '\'')
            if (key.isEmpty() || value.isEmpty()) continue

            when (key) {
                "name" -> if (name == null) name = value
                "wallpaper", "chatwallpaper" -> if (wallpaper == null) wallpaper = value
                else -> {
                    val argb = parseColorValue(value)
                    if (argb != null) colors[key] = argb else values[key] = value
                }
            }
        }

        val fallbackName = displayName
            .substringAfterLast('/')
            .removeSuffix(".attheme")
            .removeSuffix(".tdesktop-theme")
            .takeIf { it.isNotBlank() } ?: "Telegram Theme"

        return TelegramThemeFile(
            name = name?.takeIf { it.isNotBlank() } ?: fallbackName,
            colors = colors,
            values = values,
            wallpaperHint = wallpaper,
            fromDesktopZip = fromDesktopZip
        )
    }

    /** Parses a Telegram color literal to ARGB Long, or null if not a color. */
    fun parseColorValue(raw: String): Long? {
        var v = raw.trim().trim('"', '\'')
        if (v.endsWith(";")) v = v.dropLast(1).trim()
        if (v.isEmpty()) return null
        var hex: String? = null
        when {
            v.startsWith("0x", ignoreCase = true) -> hex = v.substring(2)
            v.startsWith("#") -> hex = v.substring(1)
        }
        if (hex != null) {
            if (hex.isEmpty() || hex.any { !it.isDigit() && it !in 'a'..'f' && it !in 'A'..'F' }) return null
            return when (hex.length) {
                6 -> 0xFF000000L or hex.toLong(16)
                8 -> hex.toLong(16) and 0xFFFFFFFFL
                else -> null
            }
        }
        // Decimal int (possibly negative signed ARGB or large unsigned).
        val dec = v.toLongOrNull() ?: return null
        // Only treat plausible color-sized integers as colors.
        if (dec < -0x100000000L || dec > 0xFFFFFFFFL) return null
        return dec and 0xFFFFFFFFL
    }

    /** Relative luminance (0..1) of an ARGB color. */
    fun luminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF) / 255.0
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
