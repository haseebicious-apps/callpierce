package io.github.haseebicious.callpierce

import io.github.haseebicious.callpierce.model.CallSource
import io.github.haseebicious.callpierce.model.EmergencyContact
import io.github.haseebicious.callpierce.provisioning.QrCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodecTest {

    @Test
    fun roundTripFifteenUnicodeContactsWithMultiplePhonesAndAliases() {
        val original = listOf(
            EmergencyContact(
                displayName = "أمي (Mom)",
                phoneNumbers = listOf("+971 50 111 2222", "0501112222"),
                aliases = listOf("أم أحمد", "Fatima Al Mansoori"),
                enabledSources = CallSource.ALL,
                volumePercent = 100,
            ),
            EmergencyContact(
                displayName = "أبي (Dad)",
                phoneNumbers = listOf("+971 55 333 4444"),
                aliases = listOf("Abu Ahmed", "Dr. Khalid"),
                enabledSources = setOf(CallSource.CELLULAR, CallSource.WHATSAPP, CallSource.GOOGLE_MEET),
                volumePercent = 95,
            ),
            EmergencyContact(
                displayName = "José García",
                phoneNumbers = listOf("+1 (415) 555-0192", "+34 612 345 678"),
                aliases = listOf("Pepe", "Jose G."),
                enabledSources = setOf(CallSource.WHATSAPP, CallSource.TELEGRAM),
                volumePercent = 85,
            ),
            EmergencyContact(
                displayName = "Zoë Müller",
                phoneNumbers = listOf("+49 151 23456789"),
                aliases = listOf("Zoe M"),
                enabledSources = setOf(CallSource.SIGNAL, CallSource.GOOGLE_MEET),
                volumePercent = 90,
            ),
            EmergencyContact(
                displayName = "山田 太郎",
                phoneNumbers = listOf("+81 90-1234-5678"),
                aliases = listOf("Taro Yamada"),
                enabledSources = CallSource.ALL,
                volumePercent = 100,
            ),
        ) + (6..15).map { idx ->
            EmergencyContact(
                displayName = "Family Member $idx 🚨",
                phoneNumbers = listOf("+971 52 000 00${idx.toString().padStart(2, '0')}"),
                aliases = listOf("Alias $idx", "Meet Name $idx"),
                enabledSources = if (idx % 2 == 0) CallSource.ALL else setOf(CallSource.GOOGLE_MEET, CallSource.WHATSAPP),
                volumePercent = (70 + (idx * 2)).coerceAtMost(100),
            )
        }

        assertEquals(15, original.size)

        val encoded = QrCodec.encodeToQrPayload(original)
        assertTrue("Expected CP1: prefix, got: ${encoded.take(10)}", encoded.startsWith(QrCodec.PREFIX))
        assertTrue("Expected compact compressed payload (<1800 chars), got ${encoded.length}", encoded.length < 1800)

        val decodedResult = QrCodec.decodeFromQrPayload(encoded)
        assertTrue("Decode failed: ${decodedResult.exceptionOrNull()}", decodedResult.isSuccess)
        val decoded = decodedResult.getOrThrow()

        assertEquals(original.size, decoded.size)
        for (i in original.indices) {
            assertEquals(original[i].displayName, decoded[i].displayName)
            assertEquals(original[i].phoneNumbers, decoded[i].phoneNumbers)
            assertEquals(original[i].aliases, decoded[i].aliases)
            assertEquals(original[i].enabledSources, decoded[i].enabledSources)
            assertEquals(original[i].volumePercent, decoded[i].volumePercent)
        }
    }

    @Test
    fun rejectsInvalidPrefixEmptyAndCorruptedPayloads() {
        assertTrue(QrCodec.decodeFromQrPayload("").isFailure)
        assertTrue(QrCodec.decodeFromQrPayload("CP1:").isFailure)
        assertTrue(QrCodec.decodeFromQrPayload("CP2:eJwLAAA=").isFailure)
        assertTrue(QrCodec.decodeFromQrPayload("https://example.com").isFailure)
        assertTrue(QrCodec.decodeFromQrPayload("CP1:!!!not-valid-base64!!!").isFailure)

        val valid = QrCodec.encodeToQrPayload(
            listOf(EmergencyContact(displayName = "Mom", phoneNumbers = listOf("+971501234567")))
        )
        // Truncate compressed stream to simulate corruption
        val corrupted = valid.dropLast(6)
        assertTrue(QrCodec.decodeFromQrPayload(corrupted).isFailure)
    }

    @Test
    fun prettyJsonExportAndImportRoundTrip() {
        val contacts = listOf(
            EmergencyContact(
                displayName = "Spouse",
                phoneNumbers = listOf("+971 50 987 6543"),
                aliases = listOf("Habibi"),
                enabledSources = setOf(CallSource.GOOGLE_MEET, CallSource.WHATSAPP, CallSource.CELLULAR),
                volumePercent = 100,
            )
        )
        val json = QrCodec.encodeToPrettyJson(contacts)
        val decoded = QrCodec.decodeFromJsonOrQr(json).getOrThrow()
        assertEquals(1, decoded.size)
        assertEquals("Spouse", decoded[0].displayName)
        assertEquals(listOf("+971 50 987 6543"), decoded[0].phoneNumbers)
        assertEquals(listOf("Habibi"), decoded[0].aliases)
        assertEquals(contacts[0].enabledSources, decoded[0].enabledSources)
    }
}
