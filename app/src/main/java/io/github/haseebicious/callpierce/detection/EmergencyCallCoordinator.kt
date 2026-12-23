package io.github.haseebicious.callpierce.detection

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import io.github.haseebicious.callpierce.data.CallPierceRepository
import io.github.haseebicious.callpierce.data.LiveCaptureStore
import io.github.haseebicious.callpierce.matcher.AllowlistMatcher
import io.github.haseebicious.callpierce.model.AuditEventType
import io.github.haseebicious.callpierce.model.CallSource
import io.github.haseebicious.callpierce.model.CapturedNotification
import io.github.haseebicious.callpierce.siren.SirenForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ActiveSirenState(
    val callKey: String,
    val callerLabel: String,
    val sourceLabel: String,
    val startedAtMillis: Long,
    val failsafeSeconds: Int,
    val isSelfTest: Boolean = false,
)

/**
 * Single thread-safe coordinator receiving events from both the VoIP/Dialer NotificationListener
 * and Cellular Telephony detectors, applying matching, debouncing, suppression, and controlling
 * [SirenForegroundService].
 */
class EmergencyCallCoordinator(
    private val context: Context,
    private val repository: CallPierceRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tracker = CallSessionTracker()

    private val _activeSiren = MutableStateFlow<ActiveSirenState?>(null)
    val activeSiren: StateFlow<ActiveSirenState?> = _activeSiren.asStateFlow()

    fun onNotificationPosted(
        snapshot: CallNotificationSnapshot,
        callPersonSummary: String?,
    ) {
        scope.launch {
            val settings = repository.getSettings()
            val monitoredApp = settings.monitoredApps.firstOrNull {
                it.packageName == snapshot.packageName && it.enabled
            }

            val isDialerBackup = monitoredApp?.isDialerBackup == true
            val isEnabledVoip = monitoredApp != null && !isDialerBackup

            val decision = CallNotificationClassifier.classify(
                snapshot = snapshot,
                isEnabledVoipPackage = isEnabledVoip,
                isDialerBackupPackage = isDialerBackup,
            )

            // Handle answered / ended / missed transitions immediately, even if master switch changed
            when (decision.classification) {
                CallClassification.ONGOING_OR_ANSWERED,
                CallClassification.MISSED_OR_ENDED -> {
                    val wasActive = tracker.onAnsweredOrDismissed(
                        snapshot.key,
                        System.currentTimeMillis()
                    )
                    if (wasActive) {
                        stopSirenInternal(reason = "Call answered/ended (${decision.reason})")
                    }
                    recordCaptureIfActive(
                        snapshot = snapshot,
                        callPersonSummary = callPersonSummary,
                        decision = decision,
                        matched = false,
                        matchReason = "Stopped/ignored: ${decision.reason}",
                    )
                    return@launch
                }

                CallClassification.NOT_A_CALL -> {
                    if (monitoredApp != null) {
                        recordCaptureIfActive(
                            snapshot = snapshot,
                            callPersonSummary = callPersonSummary,
                            decision = decision,
                            matched = false,
                            matchReason = decision.reason,
                        )
                    }
                    return@launch
                }

                CallClassification.INCOMING_RINGING -> Unit
            }

            if (!settings.masterEnabled) {
                recordCaptureIfActive(
                    snapshot = snapshot,
                    callPersonSummary = callPersonSummary,
                    decision = decision,
                    matched = false,
                    matchReason = "CallPierce master protection is paused",
                )
                return@launch
            }

            val source = monitoredApp?.source ?: CallSource.CUSTOM
            val contacts = repository.getContacts()
            val match = AllowlistMatcher.findMatch(
                candidateStrings = snapshot.candidateStrings,
                source = source,
                contacts = contacts,
            )

            if (match == null) {
                recordCaptureIfActive(
                    snapshot = snapshot,
                    callPersonSummary = callPersonSummary,
                    decision = decision,
                    matched = false,
                    matchReason = "No allowlist match for ${source.label} (candidates: ${snapshot.candidateStrings.take(3)})",
                )
                return@launch
            }

            val action = tracker.onIncomingMatched(snapshot.key, System.currentTimeMillis())
            when (action) {
                CallSessionTracker.TriggerAction.DEBOUNCED_ALREADY_ACTIVE -> {
                    recordCaptureIfActive(
                        snapshot = snapshot,
                        callPersonSummary = callPersonSummary,
                        decision = decision,
                        matched = true,
                        matchReason = "Matched ${match.contact.displayName} (${match.matchedBy}) — debounced (already ringing)",
                    )
                }

                CallSessionTracker.TriggerAction.SUPPRESSED_DISMISSED -> {
                    recordCaptureIfActive(
                        snapshot = snapshot,
                        callPersonSummary = callPersonSummary,
                        decision = decision,
                        matched = true,
                        matchReason = "Matched ${match.contact.displayName} (${match.matchedBy}) — suppressed after user stop",
                    )
                }

                CallSessionTracker.TriggerAction.START_SIREN -> {
                    recordCaptureIfActive(
                        snapshot = snapshot,
                        callPersonSummary = callPersonSummary,
                        decision = decision,
                        matched = true,
                        matchReason = "TRIGGERED SIREN for ${match.contact.displayName} via ${match.matchedBy} (${match.matchedValue})",
                    )
                    val toneUri = match.contact.overrideToneUri ?: settings.defaultToneUri
                    startSirenService(
                        callKey = snapshot.key,
                        callerLabel = match.contact.displayName,
                        sourceLabel = monitoredApp?.displayName ?: source.label,
                        volumePercent = match.contact.volumePercent,
                        toneUri = toneUri,
                        softRampUp = settings.softRampUp,
                        vibrate = settings.vibrateDuringSiren,
                        failsafeSeconds = settings.failsafeTimeoutSeconds,
                        isSelfTest = false,
                    )
                    repository.appendAuditEvent(
                        type = AuditEventType.SIREN_TRIGGERED,
                        title = "Emergency Siren: ${match.contact.displayName}",
                        detail = "${monitoredApp?.displayName ?: source.label} matched by ${match.matchedBy} (${match.matchedValue}) at ${match.contact.volumePercent}% volume.",
                    )
                }
            }
        }
    }

    fun onNotificationRemoved(notificationKey: String) {
        scope.launch {
            val wasActive = tracker.onCallRemoved(notificationKey)
            if (wasActive) {
                stopSirenInternal(reason = "Incoming call notification dismissed/ended")
            }
        }
    }

    fun onCellularRinging(incomingNumber: String) {
        if (incomingNumber.isBlank()) return
        scope.launch {
            val settings = repository.getSettings()
            if (!settings.masterEnabled) return@launch

            val contacts = repository.getContacts()
            val match = AllowlistMatcher.findMatch(
                candidateStrings = listOf(incomingNumber),
                source = CallSource.CELLULAR,
                contacts = contacts,
            ) ?: return@launch

            val cellularKey = CELLULAR_ACTIVE_KEY
            val action = tracker.onIncomingMatched(cellularKey, System.currentTimeMillis())
            if (action == CallSessionTracker.TriggerAction.START_SIREN) {
                val toneUri = match.contact.overrideToneUri ?: settings.defaultToneUri
                startSirenService(
                    callKey = cellularKey,
                    callerLabel = match.contact.displayName,
                    sourceLabel = CallSource.CELLULAR.label,
                    volumePercent = match.contact.volumePercent,
                    toneUri = toneUri,
                    softRampUp = settings.softRampUp,
                    vibrate = settings.vibrateDuringSiren,
                    failsafeSeconds = settings.failsafeTimeoutSeconds,
                    isSelfTest = false,
                )
                repository.appendAuditEvent(
                    type = AuditEventType.SIREN_TRIGGERED,
                    title = "Emergency Siren: ${match.contact.displayName}",
                    detail = "Cellular call matched by ${match.matchedBy} (${match.matchedValue}) at ${match.contact.volumePercent}% volume.",
                )
            }
        }
    }

    fun onCellularAnsweredOrEnded(stateLabel: String) {
        scope.launch {
            val wasCellularActive = tracker.onCallRemoved(CELLULAR_ACTIVE_KEY)
            if (wasCellularActive) {
                stopSirenInternal(reason = "Cellular call state -> $stateLabel")
                return@launch
            }
            // Also stop any dialer-notification-triggered cellular siren on OFFHOOK/IDLE
            val currentKey = tracker.currentActiveKey()
            if (currentKey != null && stateLabel == "OFFHOOK") {
                tracker.dismissActive(System.currentTimeMillis())
                stopSirenInternal(reason = "Device entered OFFHOOK call state")
            }
        }
    }

    fun triggerSelfTestSiren() {
        scope.launch {
            val settings = repository.getSettings()
            val testKey = "self_test_${System.currentTimeMillis()}"
            tracker.onIncomingMatched(testKey, System.currentTimeMillis())
            startSirenService(
                callKey = testKey,
                callerLabel = "Self-Test Emergency Alert",
                sourceLabel = "CallPierce Self-Test",
                volumePercent = 85,
                toneUri = settings.defaultToneUri,
                softRampUp = settings.softRampUp,
                vibrate = settings.vibrateDuringSiren,
                failsafeSeconds = settings.failsafeTimeoutSeconds.coerceAtMost(30),
                isSelfTest = true,
            )
            repository.appendAuditEvent(
                type = AuditEventType.SELF_TEST,
                title = "Self-Test Siren Triggered",
                detail = "Verified Alarm-stream audio bypass through Silent / DND mode.",
            )
        }
    }

    fun stopActiveSiren(reason: String) {
        scope.launch {
            tracker.dismissActive(System.currentTimeMillis())
            stopSirenInternal(reason = reason)
        }
    }

    internal fun markSirenStoppedFromService(reason: String) {
        scope.launch {
            tracker.dismissActive(System.currentTimeMillis())
            val wasRunning = _activeSiren.value != null
            _activeSiren.value = null
            if (wasRunning) {
                repository.appendAuditEvent(
                    type = AuditEventType.SIREN_STOPPED,
                    title = "Siren Stopped",
                    detail = reason,
                )
            }
        }
    }

    private fun startSirenService(
        callKey: String,
        callerLabel: String,
        sourceLabel: String,
        volumePercent: Int,
        toneUri: String?,
        softRampUp: Boolean,
        vibrate: Boolean,
        failsafeSeconds: Int,
        isSelfTest: Boolean,
    ) {
        _activeSiren.value = ActiveSirenState(
            callKey = callKey,
            callerLabel = callerLabel,
            sourceLabel = sourceLabel,
            startedAtMillis = System.currentTimeMillis(),
            failsafeSeconds = failsafeSeconds,
            isSelfTest = isSelfTest,
        )
        val intent = Intent(context, SirenForegroundService::class.java).apply {
            action = SirenForegroundService.ACTION_START_SIREN
            putExtra(SirenForegroundService.EXTRA_CALL_KEY, callKey)
            putExtra(SirenForegroundService.EXTRA_CALLER_LABEL, callerLabel)
            putExtra(SirenForegroundService.EXTRA_SOURCE_LABEL, sourceLabel)
            putExtra(SirenForegroundService.EXTRA_VOLUME_PERCENT, volumePercent)
            putExtra(SirenForegroundService.EXTRA_TONE_URI, toneUri)
            putExtra(SirenForegroundService.EXTRA_SOFT_RAMP_UP, softRampUp)
            putExtra(SirenForegroundService.EXTRA_VIBRATE, vibrate)
            putExtra(SirenForegroundService.EXTRA_FAILSAFE_SECONDS, failsafeSeconds)
            putExtra(SirenForegroundService.EXTRA_IS_SELF_TEST, isSelfTest)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    private fun stopSirenInternal(reason: String) {
        _activeSiren.value = null
        val intent = Intent(context, SirenForegroundService::class.java).apply {
            action = SirenForegroundService.ACTION_STOP_SIREN
            putExtra(SirenForegroundService.EXTRA_STOP_REASON, reason)
        }
        runCatching { context.startService(intent) }
        scope.launch {
            repository.appendAuditEvent(
                type = AuditEventType.SIREN_STOPPED,
                title = "Siren Stopped",
                detail = reason,
            )
        }
    }

    private fun recordCaptureIfActive(
        snapshot: CallNotificationSnapshot,
        callPersonSummary: String?,
        decision: ClassificationDecision,
        matched: Boolean,
        matchReason: String,
    ) {
        if (!LiveCaptureStore.isCaptureActive()) return
        LiveCaptureStore.record(
            CapturedNotification(
                notificationKey = snapshot.key,
                packageName = snapshot.packageName,
                category = snapshot.category,
                template = snapshot.template,
                callType = snapshot.callType,
                showChronometer = snapshot.showChronometer,
                usesChronometer = snapshot.usesChronometer,
                hasFullScreenIntent = snapshot.hasFullScreenIntent,
                actionCount = snapshot.actionCount,
                actionTitles = snapshot.actionTitles,
                title = snapshot.title,
                text = snapshot.text,
                callPerson = callPersonSummary,
                candidateStrings = snapshot.candidateStrings,
                classification = decision.classification.name,
                matched = matched,
                matchReason = matchReason,
            )
        )
    }

    companion object {
        private const val CELLULAR_ACTIVE_KEY = "cellular:active_incoming_call"
    }
}
