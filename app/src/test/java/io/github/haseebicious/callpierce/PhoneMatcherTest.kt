package io.github.haseebicious.callpierce

import io.github.haseebicious.callpierce.matcher.PhoneMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMatcherTest {

    @Test
    fun uaeInternationalAndLocalFormatsMatch() {
        assertTrue(PhoneMatcher.matches("+971 50 123 4567", "+971501234567"))
        assertTrue(PhoneMatcher.matches("00971501234567", "+971 50 123 4567"))
        assertTrue(PhoneMatcher.matches("0501234567", "+971 50 123 4567"))
        assertTrue(PhoneMatcher.matches("+971 50 123 4567", "050-123-4567"))
        assertTrue(PhoneMatcher.matches("tel:+971501234567", "050 123 4567"))
        assertTrue(PhoneMatcher.matches("\u202A+971 50 123 4567\u202C", "0501234567"))
    }

    @Test
    fun usFormatsMatchAcrossFormattingDifferences() {
        assertTrue(PhoneMatcher.matches("+1 (415) 555-0192", "415-555-0192"))
        assertTrue(PhoneMatcher.matches("1-415-555-0192", "(415) 555 0192"))
        assertTrue(PhoneMatcher.matches("0014155550192", "+14155550192"))
        assertTrue(PhoneMatcher.matches("555-0192", "+1 (415) 555-0192"))
    }

    @Test
    fun rejectsDifferentAreaCodesAndDifferentNumbers() {
        assertFalse(PhoneMatcher.matches("+1 212 555 0192", "+1 312 555 0192"))
        assertFalse(PhoneMatcher.matches("212-555-0192", "312-555-0192"))
        assertFalse(PhoneMatcher.matches("+971 50 123 4567", "+971 55 123 4567"))
        assertFalse(PhoneMatcher.matches("0501234567", "0501234568"))
    }

    @Test
    fun rejectsShortNumbersAndTimers() {
        assertNull(PhoneMatcher.normalizeDigits("911"))
        assertNull(PhoneMatcher.normalizeDigits("123456"))
        assertNull(PhoneMatcher.normalizeDigits("00:15"))
        assertNull(PhoneMatcher.normalizeDigits(""))
        assertNull(PhoneMatcher.normalizeDigits("   "))

        assertFalse(PhoneMatcher.matches("123456", "123456"))
        assertFalse(PhoneMatcher.matches("911", "+19115550192"))
        assertFalse(PhoneMatcher.matches("00:45", "+97150004500"))
    }

    @Test
    fun extractsEmbeddedPhoneNumberFromCallerString() {
        val allowlist = listOf("+971 50 123 4567", "+1 415 555 0192")
        assertEquals(
            "+971 50 123 4567",
            PhoneMatcher.matchesAnyInText("Incoming call from 050 123 4567", allowlist)
        )
        assertEquals(
            "+1 415 555 0192",
            PhoneMatcher.matchesAnyInText("WhatsApp voice call (+1 415-555-0192)", allowlist)
        )
        assertNull(PhoneMatcher.matchesAnyInText("Duration 00:45", allowlist))
    }
}
