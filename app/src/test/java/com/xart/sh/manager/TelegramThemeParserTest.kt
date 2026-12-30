package com.xart.sh.manager

import com.xart.sh.manager.core.TelegramThemeParser
import com.xart.sh.manager.core.normalizeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramThemeParserTest {

    private val sampleAttheme = """
        // Night test theme
        name=Night Test
        wallpaper=light_wallpaper_colors
        backgroundColor=0xff0e1621
        actionBarDefault=0xff17212b
        windowBackgroundWhite=0xff17212b
        windowBackgroundWhiteBlackText=0xffedf1f7
        windowBackgroundWhiteGrayText=0xff7f91a4
        windowBackgroundWhiteBlueText=0xff2aabee
        chat_inBubble=0xff182533
        chat_outBubble=0xff2b5278
        chat_outBubbleText=0xffffffff
        key_chat_inBubbleText=#edf1f7
        chats_name=-1519815
        someSize=16.5
        isAnimated=true
    """.trimIndent()

    @Test
    fun parsesAndroidAtthemeKeys() {
        val parsed = TelegramThemeParser.parseText(sampleAttheme, "night.attheme")
        assertEquals("Night Test", parsed.name)
        assertEquals(0xFF0E1621L, parsed.colors["backgroundcolor"])
        assertEquals(0xFF17212BL, parsed.colors["actionbardefault"])
        assertEquals(0xFF17212BL, parsed.colors["windowbackgroundwhite"])
        assertEquals(0xFFEDF1F7L, parsed.colors["windowbackgroundwhiteblacktext"])
        assertEquals(0xFF7F91A4L, parsed.colors["windowbackgroundwhitegraytext"])
        assertEquals(0xFF182533L, parsed.colors["chatinbubble"])
        assertEquals(0xFF2B5278L, parsed.colors["chatoutbubble"])
        assertEquals(0xFFFFFFFFL, parsed.colors["chatoutbubbletext"])
        // key_ prefix is stripped during normalization
        assertEquals(0xFFEDF1F7L, parsed.colors["chatinbubbletext"])
        assertEquals("16.5", parsed.values["somesize"])
        assertEquals("true", parsed.values["isanimated"])
    }

    @Test
    fun parsesDesktopColonFormat() {
        val desktop = """
            windowBg: #ffffff;
            textFg: #14181f;
            msgOutBg: #eeffde;
        """.trimIndent()
        val parsed = TelegramThemeParser.parseText(desktop, "day.tdesktop-theme", fromDesktopZip = true)
        assertEquals(0xFFFFFFFFL, parsed.colors["windowbg"])
        assertEquals(0xFF14181FL, parsed.colors["textfg"])
        assertEquals(0xFFEEFFDEL, parsed.colors["msgoutbg"])
        assertTrue(parsed.fromDesktopZip)
    }

    @Test
    fun colorValueVariants() {
        assertEquals(0xFFAABBCCL, TelegramThemeParser.parseColorValue("0xAABBCC"))
        assertEquals(0x80AABBCCL, TelegramThemeParser.parseColorValue("0x80AABBCC"))
        assertEquals(0xFFAABBCCL, TelegramThemeParser.parseColorValue("#aabbcc"))
        assertEquals(0xFF000000L, TelegramThemeParser.parseColorValue("-16777216"))
        assertNull(TelegramThemeParser.parseColorValue("16.5"))
        assertNull(TelegramThemeParser.parseColorValue("true"))
        assertNull(TelegramThemeParser.parseColorValue("not-a-color"))
    }

    @Test
    fun keyNormalization() {
        assertEquals("windowbackgroundwhitebluetext", "key_windowBackgroundWhiteBlueText".normalizeKey())
        assertEquals("chatinbubbletext", "chat_inBubbleText".normalizeKey())
    }

    @Test
    fun garbageIsRejectedByParse() {
        assertNull(TelegramThemeParser.parse("hello world no separators".toByteArray(), "x.attheme"))
        assertNull(TelegramThemeParser.parse(ByteArray(0), "x.attheme"))
    }
}
