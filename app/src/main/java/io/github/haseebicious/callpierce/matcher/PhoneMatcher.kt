package io.github.haseebicious.callpierce.matcher

/**
 * Pure-Kotlin phone number normalizer and matcher.
 *
 * Handles international E.164 prefixes (`+971`, `00971`, `+1`), local trunk zeros (`050...`),
 * spaces/dashes/parentheses, bidi marks, and `tel:` URIs while rejecting short numbers (< 7 digits).
 */
object PhoneMatcher {

    const val MIN_DIGITS = 7

    private val PHONE_CANDIDATE_REGEX = Regex("""\+?\d[\d\s\-().\u00A0\u200B-\u200F\u202A-\u202E]{5,}\d""")

    /**
     * Extracts normalized canonical digits from a raw phone string.
     * - Strips `tel:` prefix and all non-digit characters.
     * - Converts leading international exit prefix `00` to bare country-code digits.
     * - Returns null if fewer than [MIN_DIGITS] digits remain.
     */
    fun normalizeDigits(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().removePrefix("tel:").removePrefix("TEL:")
        val digits = buildString(cleaned.length) {
            for (ch in cleaned) {
                if (ch in '0'..'9') append(ch)
            }
        }
        if (digits.length < MIN_DIGITS) return null
        // Convert leading "00" international dialing prefix (e.g. 00971501234567 -> 971501234567)
        val normalized = if (digits.startsWith("00") && digits.length >= MIN_DIGITS + 2) {
            digits.drop(2)
        } else {
            digits
        }
        return normalized.takeIf { it.length >= MIN_DIGITS }
    }

    /**
     * Strips leading local trunk zero(s) for suffix comparison (e.g. UAE `0501234567` -> `501234567`).
     */
    private fun significantDigits(canonicalDigits: String): String {
        val stripped = canonicalDigits.trimStart('0')
        return if (stripped.length >= MIN_DIGITS) stripped else canonicalDigits
    }

    /**
     * Returns true if two raw phone strings refer to the same phone number.
     */
    fun matches(candidateRaw: String?, allowlistedRaw: String?): Boolean {
        val a = normalizeDigits(candidateRaw) ?: return false
        val b = normalizeDigits(allowlistedRaw) ?: return false

        // 1. Exact canonical match (handles +971501234567 == 00971501234567)
        if (a == b) return true

        val sigA = significantDigits(a)
        val sigB = significantDigits(b)
        if (sigA == sigB) return true

        val minLen = minOf(sigA.length, sigB.length)
        if (minLen < MIN_DIGITS) return false

        // 2. If both have >= 10 significant digits (e.g. full national or E.164 with country code),
        // require trailing 10 digits to match so differing 10-digit area codes do not collide.
        if (minLen >= 10) {
            return sigA.takeLast(10) == sigB.takeLast(10)
        }

        // 3. One side is a 7..9 digit local/national number (e.g. UAE 0501234567 -> 9 significant digits
        // matched against +971501234567 -> 12 digits). Compare trailing minLen digits (9, 8, or 7).
        return sigA.takeLast(minLen) == sigB.takeLast(minLen)
    }

    /**
     * Checks if any phone number embedded inside [candidateString] (or the string itself)
     * matches any phone number in [allowlistedNumbers].
     */
    fun matchesAnyInText(candidateString: String?, allowlistedNumbers: List<String>): String? {
        if (candidateString.isNullOrBlank() || allowlistedNumbers.isEmpty()) return null

        // Direct whole-string check first
        for (allowed in allowlistedNumbers) {
            if (matches(candidateString, allowed)) return allowed
        }

        // Embedded phone segments (e.g., "Voice call from +971 50 123 4567")
        val extracted = PHONE_CANDIDATE_REGEX.findAll(candidateString).map { it.value }.toList()
        for (segment in extracted) {
            for (allowed in allowlistedNumbers) {
                if (matches(segment, allowed)) return allowed
            }
        }
        return null
    }
}
