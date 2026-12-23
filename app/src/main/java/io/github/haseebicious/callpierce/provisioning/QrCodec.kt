package io.github.haseebicious.callpierce.provisioning

import io.github.haseebicious.callpierce.model.CallSource
import io.github.haseebicious.callpierce.model.EmergencyContact
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Offline serverless provisioning codec.
 *
 * QR format: `CP1:` + Base64URL(Deflate(compact JSON v1 `{"v":1,"c":[...]}`))
 * File format: Pretty-printed JSON v1 payload for SAF `.json` export/import fallback.
 */
object QrCodec {

    const val PREFIX = "CP1:"
    const val SCHEMA_VERSION = 1
    /** Comfortable QR capacity threshold (Version ~20-25 at EC level M) */
    const val RECOMMENDED_MAX_QR_CHARS = 1800

    private const val MAX_DECOMPRESSED_BYTES = 256 * 1024

    private val compactJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    @Serializable
    internal data class CompactPayload(
        @SerialName("v") val version: Int = SCHEMA_VERSION,
        @SerialName("c") val contacts: List<CompactContact>,
    )

    @Serializable
    internal data class CompactContact(
        @SerialName("n") val displayName: String,
        @SerialName("p") val phoneNumbers: List<String> = emptyList(),
        @SerialName("a") val aliases: List<String> = emptyList(),
        @SerialName("s") val sources: String? = null,
        @SerialName("v") val volumePercent: Int = 100,
    )

    @Serializable
    data class JsonExportEnvelope(
        val version: Int = SCHEMA_VERSION,
        val app: String = "CallPierce",
        val contacts: List<EmergencyContact>,
    )

    fun encodeToQrPayload(contacts: List<EmergencyContact>): String {
        val compactContacts = contacts.map { contact ->
            val sourceString = if (contact.enabledSources == CallSource.ALL) {
                null // omit default ALL to minimize QR density
            } else {
                contact.enabledSources.map { it.shortCode }.sorted().joinToString("")
            }
            CompactContact(
                displayName = contact.displayName.trim(),
                phoneNumbers = contact.phoneNumbers.map { it.trim() }.filter { it.isNotEmpty() },
                aliases = contact.aliases.map { it.trim() }.filter { it.isNotEmpty() },
                sources = sourceString,
                volumePercent = contact.volumePercent.coerceIn(30, 100),
            )
        }
        val payload = CompactPayload(version = SCHEMA_VERSION, contacts = compactContacts)
        val rawBytes = compactJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val compressed = deflate(rawBytes)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return PREFIX + encoded
    }

    fun decodeFromQrPayload(qrText: String): Result<List<EmergencyContact>> = runCatching {
        val trimmed = qrText.trim()
        require(trimmed.startsWith(PREFIX)) {
            "Invalid CallPierce QR prefix (expected '$PREFIX')"
        }
        val b64 = trimmed.removePrefix(PREFIX)
        require(b64.isNotEmpty()) { "Empty CallPierce QR payload" }

        val compressed = Base64.getUrlDecoder().decode(b64)
        val jsonBytes = inflate(compressed)
        val payload = compactJson.decodeFromString<CompactPayload>(jsonBytes.toString(Charsets.UTF_8))

        require(payload.version == SCHEMA_VERSION) {
            "Unsupported CallPierce QR version: ${payload.version}"
        }

        payload.contacts.map { item ->
            require(item.displayName.isNotBlank()) { "Contact displayName cannot be blank" }
            val parsedSources = if (item.sources.isNullOrBlank()) {
                CallSource.ALL
            } else {
                item.sources.mapNotNull { ch -> CallSource.fromShortCode(ch.toString()) }
                    .toSet()
                    .ifEmpty { CallSource.ALL }
            }
            EmergencyContact(
                id = UUID.randomUUID().toString(),
                displayName = item.displayName.trim(),
                phoneNumbers = item.phoneNumbers.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                aliases = item.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                enabledSources = parsedSources,
                enabled = true,
                volumePercent = item.volumePercent.coerceIn(30, 100),
                overrideToneUri = null,
            )
        }
    }

    fun encodeToPrettyJson(contacts: List<EmergencyContact>): String {
        val sanitized = contacts.map {
            it.copy(overrideToneUri = null) // local device URIs don't transfer across devices
        }
        return prettyJson.encodeToString(JsonExportEnvelope(contacts = sanitized))
    }

    fun decodeFromJsonOrQr(rawText: String): Result<List<EmergencyContact>> {
        val trimmed = rawText.trim()
        if (trimmed.startsWith(PREFIX)) {
            return decodeFromQrPayload(trimmed)
        }
        return runCatching {
            // Try full envelope first
            val envelopeResult = runCatching {
                prettyJson.decodeFromString<JsonExportEnvelope>(trimmed)
            }
            if (envelopeResult.isSuccess) {
                val env = envelopeResult.getOrThrow()
                require(env.version == SCHEMA_VERSION) {
                    "Unsupported backup schema version: ${env.version}"
                }
                return@runCatching env.contacts.map {
                    it.copy(
                        id = UUID.randomUUID().toString(),
                        volumePercent = it.volumePercent.coerceIn(30, 100),
                        overrideToneUri = null,
                    )
                }
            }
            // Fallback: compact JSON directly
            val compact = compactJson.decodeFromString<CompactPayload>(trimmed)
            require(compact.version == SCHEMA_VERSION) {
                "Unsupported compact schema version: ${compact.version}"
            }
            compact.contacts.map { item ->
                EmergencyContact(
                    id = UUID.randomUUID().toString(),
                    displayName = item.displayName.trim(),
                    phoneNumbers = item.phoneNumbers,
                    aliases = item.aliases,
                    enabledSources = item.sources?.mapNotNull {
                        CallSource.fromShortCode(it.toString())
                    }?.toSet()?.ifEmpty { CallSource.ALL } ?: CallSource.ALL,
                    volumePercent = item.volumePercent.coerceIn(30, 100),
                )
            }
        }
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count > 0) out.write(buf, 0, count)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(input: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            var total = 0
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) {
                        throw IllegalArgumentException("Truncated or corrupt Deflate stream")
                    }
                    break
                }
                total += count
                if (total > MAX_DECOMPRESSED_BYTES) {
                    throw IllegalArgumentException("QR payload exceeds maximum allowed size")
                }
                out.write(buf, 0, count)
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
