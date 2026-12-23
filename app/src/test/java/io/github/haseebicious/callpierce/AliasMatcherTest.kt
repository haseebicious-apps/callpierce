package io.github.haseebicious.callpierce

import io.github.haseebicious.callpierce.matcher.AliasMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AliasMatcherTest {

    @Test
    fun stripsBidiAndInvisibleMarksIncludingRtlArabic() {
        val whatsappCaller = "\u200F\u202Aأمي الحبيبة\u202C\u200E"
        assertTrue(AliasMatcher.matches(whatsappCaller, "أمي الحبيبة"))

        val ltrMarked = "\u200EMom\u200F (Voice call)"
        assertTrue(AliasMatcher.matches(ltrMarked, "Mom"))
    }

    @Test
    fun normalizesDiacriticsCasingAndWhitespace() {
        assertEquals("jose garcia", AliasMatcher.normalize("  José   García  "))
        assertTrue(AliasMatcher.matches("JOSÉ GARCÍA", "Jose Garcia"))
        assertTrue(AliasMatcher.matches("Zoë   Müller", "zoe muller"))
    }

    @Test
    fun matchesWordBoundaryEmbeddedCallerStrings() {
        assertTrue(AliasMatcher.matches("Sarah Connor (Voice call)", "Sarah Connor"))
        assertTrue(AliasMatcher.matches("Dr. Ahmed - Google Meet video call", "Dr. Ahmed"))
        assertTrue(AliasMatcher.matches("Incoming call: Dad", "Dad"))
    }

    @Test
    fun rejectsNearNamesAndTooShortAliases() {
        assertFalse(AliasMatcher.matches("Alex", "Al"))
        assertFalse(AliasMatcher.matches("Moment", "Mom"))
        assertFalse(AliasMatcher.matches("Mohammed", "Ham"))
        assertFalse(AliasMatcher.matches("Alice", "A"))
        assertFalse(AliasMatcher.matches("Alice", ""))
        assertFalse(AliasMatcher.matches("Alice", "   "))
    }
}
