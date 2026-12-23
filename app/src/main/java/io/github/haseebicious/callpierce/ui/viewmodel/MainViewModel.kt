package io.github.haseebicious.callpierce.ui.viewmodel

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.haseebicious.callpierce.CallPierceApp
import io.github.haseebicious.callpierce.data.LiveCaptureStore
import io.github.haseebicious.callpierce.detection.ActiveSirenState
import io.github.haseebicious.callpierce.detection.CallPierceNotificationListener
import io.github.haseebicious.callpierce.health.SystemHealthChecker
import io.github.haseebicious.callpierce.health.SystemHealthReport
import io.github.haseebicious.callpierce.matcher.PhoneMatcher
import io.github.haseebicious.callpierce.model.AppSettings
import io.github.haseebicious.callpierce.model.AuditEvent
import io.github.haseebicious.callpierce.model.AuditEventType
import io.github.haseebicious.callpierce.model.CallSource
import io.github.haseebicious.callpierce.model.CapturedNotification
import io.github.haseebicious.callpierce.model.EmergencyContact
import io.github.haseebicious.callpierce.model.ScheduleConfig
import io.github.haseebicious.callpierce.schedule.MorningUnmuteScheduler
import io.github.haseebicious.callpierce.shizuku.ShizukuDndHelper
import io.github.haseebicious.callpierce.shizuku.ShizukuStatus
import io.github.haseebicious.callpierce.siren.SirenForegroundService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app: CallPierceApp = application as CallPierceApp
    private val repository = app.repository
    private val coordinator = app.coordinator

    val contacts: StateFlow<List<EmergencyContact>> = repository.contactsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<AppSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val schedule: StateFlow<ScheduleConfig> = repository.scheduleFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ScheduleConfig())

    val auditLog: StateFlow<List<AuditEvent>> = repository.auditLogFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeSiren: StateFlow<ActiveSirenState?> = coordinator.activeSiren

    val capturedNotifications: StateFlow<List<CapturedNotification>> = LiveCaptureStore.entries
    val captureUntilMillis: StateFlow<Long> = LiveCaptureStore.captureUntilMillis

    private val _healthReport = MutableStateFlow(SystemHealthChecker.evaluate(application))
    val healthReport: StateFlow<SystemHealthReport> = _healthReport.asStateFlow()

    private val _shizukuStatus = MutableStateFlow(ShizukuDndHelper.getStatus())
    val shizukuStatus: StateFlow<ShizukuStatus> = _shizukuStatus.asStateFlow()

    val selfTestCountdown: StateFlow<Int?> = SirenForegroundService.selfTestCountdown

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    init {
        viewModelScope.launch {
            CallPierceNotificationListener.isListenerConnected.collect {
                refreshSystemState()
            }
        }
        viewModelScope.launch {
            SirenForegroundService.isMonitorRunning.collect {
                _healthReport.value = SystemHealthChecker.evaluate(app)
            }
        }
    }

    fun refreshSystemState() {
        coordinator.syncMonitorService()
        _healthReport.value = SystemHealthChecker.evaluate(app)
        _shizukuStatus.value = ShizukuDndHelper.getStatus()
        app.telephonyMonitor.registerIfPermitted()
    }

    fun startBackgroundGuard() {
        coordinator.syncMonitorService()
        viewModelScope.launch {
            delay(400L)
            _healthReport.value = SystemHealthChecker.evaluate(app)
        }
    }

    fun forceRebindNotificationListener() {
        CallPierceNotificationListener.requestRebindIfNeeded(app, forceComponentToggle = true)
        viewModelScope.launch {
            delay(1200L)
            refreshSystemState()
        }
        postBanner("Requested Notification Listener rebind")
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun postBanner(message: String) {
        _statusBanner.value = message
    }

    fun setMasterEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(masterEnabled = enabled) }
            coordinator.syncMonitorService()
        }
    }

    fun startDelayedSelfTest() {
        coordinator.armOrCancelDelayedSelfTest(delaySeconds = 5)
    }

    fun stopActiveSiren() {
        coordinator.stopActiveSiren("Stopped from CallPierce dashboard")
    }

    // --- Contacts ---
    fun upsertContact(contact: EmergencyContact) {
        viewModelScope.launch {
            repository.upsertContact(contact)
            postBanner("Saved ${contact.displayName}")
        }
    }

    fun deleteContact(contactId: String) {
        viewModelScope.launch {
            repository.deleteContact(contactId)
        }
    }

    fun toggleContactEnabled(contactId: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.toggleContactEnabled(contactId, enabled)
        }
    }

    fun importContacts(incoming: List<EmergencyContact>, replaceExisting: Boolean) {
        viewModelScope.launch {
            val count = repository.importContacts(incoming, replaceExisting)
            val mode = if (replaceExisting) "Replaced allowlist with" else "Merged"
            repository.appendAuditEvent(
                type = AuditEventType.PROVISIONING,
                title = "Allowlist Provisioned",
                detail = "$mode $count emergency contact(s).",
            )
            postBanner("$mode $count contact(s)")
        }
    }

    // --- Live Debugger ---
    fun toggleLiveCapture() {
        if (LiveCaptureStore.isCaptureActive()) {
            LiveCaptureStore.stopCapture()
        } else {
            LiveCaptureStore.startCapture()
        }
    }

    fun clearCapturedEntries() {
        LiveCaptureStore.clear()
    }

    fun whitelistCapturedCaller(entry: CapturedNotification) {
        viewModelScope.launch {
            val phones = mutableListOf<String>()
            val names = mutableListOf<String>()
            for (candidate in entry.candidateStrings) {
                val normPhone = PhoneMatcher.normalizeDigits(candidate)
                if (normPhone != null && candidate.count { it.isDigit() } >= 7) {
                    phones.add(candidate.removePrefix("tel:").trim())
                } else if (candidate.trim().length >= 2) {
                    names.add(candidate.trim())
                }
            }

            val bestDisplayName = entry.title?.trim()?.takeIf { it.length >= 2 }
                ?: names.firstOrNull()
                ?: phones.firstOrNull()
                ?: "Whitelisted Caller"

            val extraAliases = names.filterNot { it.equals(bestDisplayName, ignoreCase = true) }.distinct()

            // Determine CallSource from packageName
            val matchedApp = settings.value.monitoredApps.firstOrNull { it.packageName == entry.packageName }
            val source = matchedApp?.source ?: CallSource.CUSTOM

            // Ensure custom app is monitored if not already in monitored list
            if (matchedApp == null) {
                repository.addCustomMonitoredApp(entry.packageName, entry.packageName)
            } else if (!matchedApp.enabled) {
                repository.toggleMonitoredApp(entry.packageName, true)
            }

            val contact = EmergencyContact(
                displayName = bestDisplayName,
                phoneNumbers = phones.distinct(),
                aliases = extraAliases,
                enabledSources = CallSource.ALL,
                enabled = true,
                volumePercent = 100,
            )
            repository.importContacts(listOf(contact), replaceExisting = false)
            repository.appendAuditEvent(
                type = AuditEventType.SYSTEM,
                title = "Whitelisted from Live Debugger",
                detail = "Added '$bestDisplayName' (${source.label}, ${entry.packageName}).",
            )
            postBanner("Whitelisted '$bestDisplayName'")
        }
    }

    // --- Settings ---
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            repository.updateSettings(transform)
        }
    }

    fun toggleMonitoredApp(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.toggleMonitoredApp(packageName, enabled)
        }
    }

    fun addCustomMonitoredApp(packageName: String, displayName: String) {
        viewModelScope.launch {
            repository.addCustomMonitoredApp(packageName, displayName)
            postBanner("Added $displayName to monitored apps")
        }
    }

    fun removeCustomMonitoredApp(packageName: String) {
        viewModelScope.launch {
            repository.removeCustomMonitoredApp(packageName)
        }
    }

    fun clearAuditLog() {
        viewModelScope.launch {
            repository.clearAuditLog()
        }
    }

    // --- Schedule ---
    fun updateSchedule(transform: (ScheduleConfig) -> ScheduleConfig) {
        viewModelScope.launch {
            repository.updateSchedule(transform)
            val updated = repository.getSchedule()
            MorningUnmuteScheduler.syncSchedule(app, updated)
        }
    }

    fun requestShizukuPermission() {
        val ok = ShizukuDndHelper.requestPermission()
        if (!ok) {
            postBanner("Shizuku is not running. Start Shizuku app first (optional).")
        }
        _shizukuStatus.value = ShizukuDndHelper.getStatus()
    }

    fun testClearDndViaShizuku() {
        viewModelScope.launch {
            val result = ShizukuDndHelper.clearManualDnd(app)
            result.fold(
                onSuccess = { msg ->
                    repository.appendAuditEvent(AuditEventType.MORNING_UNMUTE, "Shizuku DND Test", msg)
                    postBanner(msg)
                },
                onFailure = { err ->
                    postBanner(err.message ?: "Shizuku DND clear failed")
                }
            )
            _shizukuStatus.value = ShizukuDndHelper.getStatus()
        }
    }

    fun queryLauncherApps(): List<InstalledAppInfo> {
        val pm = app.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(intent, 0)
        return activities
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == app.packageName) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.takeIf(String::isNotBlank) ?: pkg
                InstalledAppInfo(packageName = pkg, label = label)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }
}
