package com.xart.sh.manager.core

/**
 * Detects phone numbers inside message text (after digit normalization)
 * and returns them in canonical English-digit form.
 *
 * Supported shapes (Iranian numbers, plus generic international):
 *  - 09123456789 / 989123456789 / +989123456789
 *  - 0912 345 6789, 0912-345-6789, (0912) 3456789
 *  - Persian/Arabic digits in any of the above (normalized first)
 */
object PhoneDetector {

    // Matches an optional country/trunk prefix followed by an Iranian mobile
    // (09xxxxxxxxx) or a generic 10-13 digit international number.
    private val IRANIAN = Regex(
        """(?<!\d)(?:\+?98|0)?[\s\-]?9\d{9}(?!\d)"""
    )
    private val GENERIC = Regex(
        """(?<!\d)\+?\d[\d\s\-]{8,14}\d(?!\d)"""
    )

    data class Found(val raw: String, val normalized: String, val start: Int, val end: Int)

    /** All phone numbers in [text], normalized to English digits. */
    fun findAll(text: String): List<Found> {
        val normalizedText = DigitNormalizer.normalize(text)
        val result = mutableListOf<Found>()
        val seen = mutableSetOf<Pair<Int, Int>>()
        for (m in IRANIAN.findAll(normalizedText)) {
            val n = DigitNormalizer.normalizePhone(m.value)
            if (n.length >= 10 && seen.add(m.range.first to m.range.last)) {
                result += Found(m.value, n, m.range.first, m.range.last + 1)
            }
        }
        if (result.isEmpty()) {
            for (m in GENERIC.findAll(normalizedText)) {
                val n = DigitNormalizer.normalizePhone(m.value)
                if (n.filter { it.isDigit() }.length >= 10 &&
                    seen.add(m.range.first to m.range.last)
                ) {
                    result += Found(m.value, n, m.range.first, m.range.last + 1)
                }
            }
        }
        return result
    }

    fun containsPhone(text: String): Boolean = findAll(text).isNotEmpty()

    /** First phone number in [text] in English digits, or null. */
    fun first(text: String): String? = findAll(text).firstOrNull()?.normalized
}
