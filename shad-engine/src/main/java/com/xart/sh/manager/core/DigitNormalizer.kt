package com.xart.sh.manager.core

/**
 * Global Persian / Arabic-Indic digit normalization.
 *
 * Converts Persian digits (۰۱۲۳۴۵۶۷۸۹), Arabic-Indic digits (٠١٢٣٤٥٦٧٨٩)
 * and Eastern Arabic variants to English digits (0123456789).
 *
 * ۰۹۱۲۳۴۵۶۷۸۹ -> 09123456789
 * ٠٩١٢٣٤٥٦٧٨٩ -> 09123456789
 */
object DigitNormalizer {

    private val MAP: Map<Char, Char> = buildMap {
        // Persian (Extended Arabic-Indic): U+06F0..U+06F9
        for (i in 0..9) put(('۰'.code + i).toChar(), ('0'.code + i).toChar())
        // Arabic-Indic: U+0660..U+0669
        for (i in 0..9) put(('٠'.code + i).toChar(), ('0'.code + i).toChar())
    }

    /** Normalize every recognized digit in [input] to English digits. */
    fun normalize(input: String): String {
        if (input.isEmpty()) return input
        var changed = false
        val out = StringBuilder(input.length)
        for (c in input) {
            val mapped = MAP[c]
            if (mapped != null) {
                out.append(mapped)
                changed = true
            } else {
                out.append(c)
            }
        }
        return if (changed) out.toString() else input
    }

    /** True if the string contains any Persian/Arabic digit. */
    fun hasNonEnglishDigits(input: String): Boolean = input.any { MAP.containsKey(it) }

    /**
     * Normalize a phone number for storage / dialing / search:
     * digits -> English, strip spaces/dashes, keep a single leading '+'.
     */
    fun normalizePhone(input: String): String {
        val digits = normalize(input).filter { it.isDigit() || it == '+' }
        val plus = digits.startsWith("+")
        val body = digits.filter { it.isDigit() }
        return if (plus) "+$body" else body
    }
}
