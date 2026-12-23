package io.github.haseebicious.callpierce.matcher

import java.text.Normalizer
import java.util.Locale

/**
 * Pure-Kotlin caller name & alias normalizer and matcher.
 *
 * Strips Unicode NFKD diacritics, invisible bidi/zero-width marks (common in WhatsApp and RTL
 * Arabic/Hebrew locales), collapses whitespace, and supports exact or word-boundary containment
 * (e.g. `"Mom (Voice call)"`). Rejects empty or single-character aliases.
 */
object AliasMatcher {

    const val MIN_ALIAS_LENGTH = 2

    private val DIACRITICS_REGEX = Regex("""\p{Mn}+""")
    private val INVISIBLE_AND_BIDI_REGEX = Regex(
        """[\u00AD\u061C\u180E\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF]+"""
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val withoutBidi = INVISIBLE_AND_BIDI_REGEX.replace(raw, "")
        val decomposed = Normalizer.normalize(withoutBidi, Normalizer.Form.NFKD)
        val withoutDiacritics = DIACRITICS_REGEX.replace(decomposed, "")
        val collapsed = WHITESPACE_REGEX.replace(withoutDiacritics.trim(), " ")
        return collapsed.lowercase(Locale.ROOT)
    }

    /**
     * Returns true if [candidateRaw] matches [aliasRaw] either via exact normalized equality
     * or via word-boundary containment (e.g. `"Alice Smith (Voice call)"` matches `"Alice Smith"`),
     * while rejecting substring overlaps inside larger words (e.g. `"Al"` does NOT match `"Alex"`).
     */
    fun matches(candidateRaw: String?, aliasRaw: String?): Boolean {
        val normAlias = normalize(aliasRaw)
        if (normAlias.length < MIN_ALIAS_LENGTH) return false

        val normCandidate = normalize(candidateRaw)
        if (normCandidate.length < MIN_ALIAS_LENGTH) return false

        if (normCandidate == normAlias) return true

        // Unicode-aware word boundary check (preceded/followed by start/end or non-letter/non-digit)
        val pattern = Regex(
            """(?<![\p{L}\p{N}])${Regex.escape(normAlias)}(?![\p{L}\p{N}])"""
        )
        return pattern.containsMatchIn(normCandidate)
    }
}
