package io.github.haseebicious.callpierce.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class CallSource(val label: String, val shortCode: String) {
    CELLULAR("Cellular", "C"),
    GOOGLE_MEET("Google Meet", "M"),
    WHATSAPP("WhatsApp", "W"),
    TELEGRAM("Telegram", "T"),
    SIGNAL("Signal", "S"),
    CUSTOM("Custom Apps", "X");

    companion object {
        val ALL: Set<CallSource> = entries.toSet()

        fun fromShortCode(code: String): CallSource? =
            entries.firstOrNull { it.shortCode.equals(code, ignoreCase = true) }
    }
}

@Serializable
data class EmergencyContact(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val phoneNumbers: List<String> = emptyList(),
    val aliases: List<String> = emptyList(),
    val enabledSources: Set<CallSource> = CallSource.ALL,
    val enabled: Boolean = true,
    val volumePercent: Int = 100,
    val overrideToneUri: String? = null,
)

@Serializable
data class MonitoredApp(
    val packageName: String,
    val displayName: String,
    val source: CallSource,
    val enabled: Boolean = true,
    val isDialerBackup: Boolean = false,
)

@Serializable
data class AppSettings(
    val masterEnabled: Boolean = true,
    val softRampUp: Boolean = false,
    val vibrateDuringSiren: Boolean = true,
    val failsafeTimeoutSeconds: Int = 45,
    val defaultToneUri: String? = null,
    val monitoredApps: List<MonitoredApp> = DefaultMonitoredApps.defaults(),
)

@Serializable
data class ScheduleConfig(
    val enabled: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 30,
    /** Calendar.SUNDAY (1) through Calendar.SATURDAY (7) */
    val daysOfWeek: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7),
    val ringerVolumePercent: Int = 80,
    val notificationVolumePercent: Int = 70,
    val clearManualDndViaShizuku: Boolean = false,
)

@Serializable
enum class AuditEventType {
    SIREN_TRIGGERED,
    SIREN_STOPPED,
    CALL_IGNORED,
    SELF_TEST,
    MORNING_UNMUTE,
    PROVISIONING,
    SYSTEM,
}

@Serializable
data class AuditEvent(
    val id: String = UUID.randomUUID().toString(),
    val timestampMillis: Long = System.currentTimeMillis(),
    val type: AuditEventType,
    val title: String,
    val detail: String,
)

data class CapturedNotification(
    val id: String = UUID.randomUUID().toString(),
    val timestampMillis: Long = System.currentTimeMillis(),
    val notificationKey: String,
    val packageName: String,
    val category: String?,
    val template: String?,
    val callType: Int,
    val showChronometer: Boolean,
    val usesChronometer: Boolean,
    val hasFullScreenIntent: Boolean,
    val actionCount: Int,
    val actionTitles: List<String>,
    val title: String?,
    val text: String?,
    val callPerson: String?,
    val candidateStrings: List<String>,
    val classification: String,
    val matched: Boolean,
    val matchReason: String,
)
