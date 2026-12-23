package io.github.haseebicious.callpierce.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.haseebicious.callpierce.model.AppSettings
import io.github.haseebicious.callpierce.model.AuditEvent
import io.github.haseebicious.callpierce.model.AuditEventType
import io.github.haseebicious.callpierce.model.CallSource
import io.github.haseebicious.callpierce.model.DefaultMonitoredApps
import io.github.haseebicious.callpierce.model.EmergencyContact
import io.github.haseebicious.callpierce.model.MonitoredApp
import io.github.haseebicious.callpierce.model.ScheduleConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.callPierceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "callpierce_store"
)

class CallPierceRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private object Keys {
        val CONTACTS = stringPreferencesKey("contacts_json")
        val SETTINGS = stringPreferencesKey("settings_json")
        val SCHEDULE = stringPreferencesKey("schedule_json")
        val AUDIT_LOG = stringPreferencesKey("audit_log_json")
    }

    val contactsFlow: Flow<List<EmergencyContact>> = context.callPierceDataStore.data.map { prefs ->
        decodeContacts(prefs[Keys.CONTACTS])
    }

    val settingsFlow: Flow<AppSettings> = context.callPierceDataStore.data.map { prefs ->
        decodeSettings(prefs[Keys.SETTINGS])
    }

    val scheduleFlow: Flow<ScheduleConfig> = context.callPierceDataStore.data.map { prefs ->
        decodeSchedule(prefs[Keys.SCHEDULE])
    }

    val auditLogFlow: Flow<List<AuditEvent>> = context.callPierceDataStore.data.map { prefs ->
        decodeAuditLog(prefs[Keys.AUDIT_LOG])
    }

    suspend fun getContacts(): List<EmergencyContact> = contactsFlow.first()

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun getSchedule(): ScheduleConfig = scheduleFlow.first()

    suspend fun upsertContact(contact: EmergencyContact) {
        val sanitized = contact.copy(
            displayName = contact.displayName.trim(),
            phoneNumbers = contact.phoneNumbers.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            aliases = contact.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            volumePercent = contact.volumePercent.coerceIn(30, 100),
            enabledSources = contact.enabledSources.ifEmpty { CallSource.ALL },
        )
        context.callPierceDataStore.edit { prefs ->
            val current = decodeContacts(prefs[Keys.CONTACTS]).toMutableList()
            val index = current.indexOfFirst { it.id == sanitized.id }
            if (index >= 0) {
                current[index] = sanitized
            } else {
                current.add(sanitized)
            }
            prefs[Keys.CONTACTS] = json.encodeToString(current)
        }
    }

    suspend fun deleteContact(contactId: String) {
        context.callPierceDataStore.edit { prefs ->
            val updated = decodeContacts(prefs[Keys.CONTACTS]).filterNot { it.id == contactId }
            prefs[Keys.CONTACTS] = json.encodeToString(updated)
        }
    }

    suspend fun toggleContactEnabled(contactId: String, enabled: Boolean) {
        context.callPierceDataStore.edit { prefs ->
            val updated = decodeContacts(prefs[Keys.CONTACTS]).map {
                if (it.id == contactId) it.copy(enabled = enabled) else it
            }
            prefs[Keys.CONTACTS] = json.encodeToString(updated)
        }
    }

    suspend fun importContacts(incoming: List<EmergencyContact>, replaceExisting: Boolean): Int {
        var addedOrUpdatedCount = 0
        context.callPierceDataStore.edit { prefs ->
            val base = if (replaceExisting) {
                mutableListOf()
            } else {
                decodeContacts(prefs[Keys.CONTACTS]).toMutableList()
            }
            for (contact in incoming) {
                val cleaned = contact.copy(
                    displayName = contact.displayName.trim(),
                    phoneNumbers = contact.phoneNumbers.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                    aliases = contact.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                    volumePercent = contact.volumePercent.coerceIn(30, 100),
                    enabledSources = contact.enabledSources.ifEmpty { CallSource.ALL },
                )
                if (cleaned.displayName.isBlank()) continue
                val existingIdx = base.indexOfFirst {
                    it.displayName.equals(cleaned.displayName, ignoreCase = true)
                }
                if (existingIdx >= 0 && !replaceExisting) {
                    val existing = base[existingIdx]
                    base[existingIdx] = existing.copy(
                        phoneNumbers = (existing.phoneNumbers + cleaned.phoneNumbers).distinct(),
                        aliases = (existing.aliases + cleaned.aliases).distinct(),
                        enabledSources = existing.enabledSources + cleaned.enabledSources,
                        volumePercent = cleaned.volumePercent,
                    )
                } else {
                    base.add(cleaned)
                }
                addedOrUpdatedCount++
            }
            prefs[Keys.CONTACTS] = json.encodeToString(base)
        }
        return addedOrUpdatedCount
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.callPierceDataStore.edit { prefs ->
            val current = decodeSettings(prefs[Keys.SETTINGS])
            val next = transform(current)
            prefs[Keys.SETTINGS] = json.encodeToString(next)
        }
    }

    suspend fun toggleMonitoredApp(packageName: String, enabled: Boolean) {
        updateSettings { settings ->
            settings.copy(
                monitoredApps = settings.monitoredApps.map {
                    if (it.packageName == packageName) it.copy(enabled = enabled) else it
                }
            )
        }
    }

    suspend fun addCustomMonitoredApp(packageName: String, displayName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        updateSettings { settings ->
            if (settings.monitoredApps.any { it.packageName == pkg }) {
                settings.copy(
                    monitoredApps = settings.monitoredApps.map {
                        if (it.packageName == pkg) it.copy(enabled = true) else it
                    }
                )
            } else {
                settings.copy(
                    monitoredApps = settings.monitoredApps + MonitoredApp(
                        packageName = pkg,
                        displayName = displayName.ifBlank { pkg },
                        source = CallSource.CUSTOM,
                        enabled = true,
                        isDialerBackup = false,
                    )
                )
            }
        }
    }

    suspend fun removeCustomMonitoredApp(packageName: String) {
        updateSettings { settings ->
            settings.copy(
                monitoredApps = settings.monitoredApps.filterNot {
                    it.packageName == packageName && it.source == CallSource.CUSTOM
                }
            )
        }
    }

    suspend fun updateSchedule(transform: (ScheduleConfig) -> ScheduleConfig) {
        context.callPierceDataStore.edit { prefs ->
            val current = decodeSchedule(prefs[Keys.SCHEDULE])
            prefs[Keys.SCHEDULE] = json.encodeToString(transform(current))
        }
    }

    suspend fun appendAuditEvent(type: AuditEventType, title: String, detail: String) {
        context.callPierceDataStore.edit { prefs ->
            val current = decodeAuditLog(prefs[Keys.AUDIT_LOG]).toMutableList()
            current.add(
                0,
                AuditEvent(
                    type = type,
                    title = title,
                    detail = detail,
                )
            )
            val trimmed = current.take(MAX_AUDIT_EVENTS)
            prefs[Keys.AUDIT_LOG] = json.encodeToString(trimmed)
        }
    }

    suspend fun clearAuditLog() {
        context.callPierceDataStore.edit { prefs ->
            prefs[Keys.AUDIT_LOG] = json.encodeToString(emptyList<AuditEvent>())
        }
    }

    private fun decodeContacts(raw: String?): List<EmergencyContact> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<EmergencyContact>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun decodeSettings(raw: String?): AppSettings {
        if (raw.isNullOrBlank()) return AppSettings()
        val parsed = runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
        if (parsed.monitoredApps.isEmpty()) {
            return parsed.copy(monitoredApps = DefaultMonitoredApps.defaults())
        }
        // Automatically merge newly added default VoIP/dialer packages across app upgrades
        val existingPkgs = parsed.monitoredApps.map { it.packageName }.toSet()
        val missingDefaults = DefaultMonitoredApps.defaults().filterNot { it.packageName in existingPkgs }
        return if (missingDefaults.isEmpty()) {
            parsed
        } else {
            parsed.copy(monitoredApps = parsed.monitoredApps + missingDefaults)
        }
    }

    private fun decodeSchedule(raw: String?): ScheduleConfig {
        if (raw.isNullOrBlank()) return ScheduleConfig()
        return runCatching { json.decodeFromString<ScheduleConfig>(raw) }.getOrDefault(ScheduleConfig())
    }

    private fun decodeAuditLog(raw: String?): List<AuditEvent> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<AuditEvent>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private const val MAX_AUDIT_EVENTS = 150
    }
}
