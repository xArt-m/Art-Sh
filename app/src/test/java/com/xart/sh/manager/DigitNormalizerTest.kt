package com.xart.sh.manager

import com.xart.sh.manager.core.DigitNormalizer
import com.xart.sh.manager.core.PhoneDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitNormalizerTest {

    @Test fun persianDigitsBecomeEnglish() {
        assertEquals("09123456789", DigitNormalizer.normalize("۰۹۱۲۳۴۵۶۷۸۹"))
    }

    @Test fun arabicDigitsBecomeEnglish() {
        assertEquals("09123456789", DigitNormalizer.normalize("٠٩١٢٣٤٥٦٧٨٩"))
    }

    @Test fun englishDigitsUnchanged() {
        assertEquals("09123456789", DigitNormalizer.normalize("09123456789"))
    }

    @Test fun mixedTextNormalized() {
        assertEquals("سلام 123", DigitNormalizer.normalize("سلام ۱۲۳"))
    }

    @Test fun phoneNormalizationStripsSeparators() {
        assertEquals("09123456789", DigitNormalizer.normalizePhone("۰۹۱۲-۳۴۵ ۶۷۸۹"))
        assertEquals("+989123456789", DigitNormalizer.normalizePhone("+۹۸۹۱۲۳۴۵۶۷۸۹"))
    }

    @Test fun detectsPersianPhoneInMessage() {
        val found = PhoneDetector.findAll("لطفاً با ۰۹۱۲۳۴۵۶۷۸۹ تماس بگیرید")
        assertEquals(1, found.size)
        assertEquals("09123456789", found[0].normalized)
    }

    @Test fun detectsEnglishPhoneInMessage() {
        assertTrue(PhoneDetector.containsPhone("call 09123456789 please"))
    }

    @Test fun noPhoneInPlainText() {
        assertTrue(PhoneDetector.findAll("سلام، وقت بخیر").isEmpty())
    }
}
