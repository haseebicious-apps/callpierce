package io.github.haseebicious.callpierce.detection

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.haseebicious.callpierce.R
import io.github.haseebicious.callpierce.data.CallPierceRepository
import io.github.haseebicious.callpierce.data.LiveCaptureStore
import io.github.haseebicious.callpierce.data.VolumeRestoreStore
import io.github.haseebicious.callpierce.matcher.AllowlistMatcher
import io.github.haseebicious.callpierce.model.AppSettings
import io.github.haseebicious.callpierce.model.AuditEventType
import io.github.haseebicious.callpierce.model.CallSource
import io.github.haseebicious.callpierce.model.CapturedNotification
import io.github.haseebicious.callpierce.model.EmergencyContact
import io.github.haseebicious.callpierce.siren.SirenAlertActivity
import io.github.haseebicious.callpierce.siren.SirenForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil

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
 * [SirenForegroundService] (with an in-process USAGE_ALARM audio fallback if the OS ever blocks
 * starting a foreground service from the background).
 */
class EmergencyCallCoordinator(
    private val context: Context,
    private val repository: CallPierceRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tracker = CallSessionTracker()

    private val cachedContacts = AtomicReference<List<EmergencyContact>?>(null)
    private val cachedSettings = AtomicReference<AppSettings?>(null)
    private val recentlyLoggedIgnoredKeys = Collections.synchronizedSet(LinkedHashSet<String>())

    private val _activeSiren = MutableStateFlow<ActiveSirenState?>(null)
    val activeSiren: StateFlow<ActiveSirenState?> = _activeSiren.asStateFlow()

    // Fallback in-process MediaPlayer in case ForegroundServiceStartNotAllowedException occurs
    private var fallbackPlayer: MediaPlayer? = null
    private var fallbackFocusRequest: AudioFocusRequest? = null
    private var fallbackTimeoutJob: Job? = null

    init {
        // Keep hot in-memory copies so incoming calls match in <1ms without disk latency
        scope.launch {
            repository.contactsFlow.collect { list ->
                cachedContacts.set(list)
                val settings = cachedSettings.get()
                if (settings?.masterEnabled == true && SirenForegroundService.isMonitorRunning.value) {
                    SirenForegroundService.startMonitor(context, list.count { it.enabled })
                }
            }
        }
        scope.launch {
            repository.settingsFlow.collect { settings ->
                cachedSettings.set(settings)
                if (!settings.masterEnabled) {
                    SirenForegroundService.stopMonitor(context)
                }
            }
        }
    }

    fun syncMonitorService() {
        scope.launch {
            val settings = getSettingsFast()
            if (settings.masterEnabled) {
                val enabledCount = getContactsFast().count { it.enabled }
                SirenForegroundService.startMonitor(context, enabledCount)
            } else {
                SirenForegroundService.stopMonitor(context)
            }
        }
    }

    private suspend fun getSettingsFast(): AppSettings =
        cachedSettings.get() ?: repository.getSettings().also { cachedSettings.set(it) }

    private suspend fun getContactsFast(): List<EmergencyContact> =
        cachedContacts.get() ?: repository.getContacts().also { cachedContacts.set(it) }

    fun onNotificationPosted(
        snapshot: CallNotificationSnapshot,
        callPersonSummary: String?,
    ) {
        scope.launch {
            val settings = getSettingsFast()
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
                    recentlyLoggedIgnoredKeys.remove(snapshot.key)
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
            val contacts = getContactsFast()
            val match = AllowlistMatcher.findMatch(
                candidateStrings = snapshot.candidateStrings,
                source = source,
                contacts = contacts,
            )

            if (match == null) {
                val preview = snapshot.candidateStrings.take(2).joinToString(" / ").ifEmpty { "(no caller text)" }
                recordCaptureIfActive(
                    snapshot = snapshot,
                    callPersonSummary = callPersonSummary,
                    decision = decision,
                    matched = false,
                    matchReason = "No allowlist match for ${source.label} (candidates: $preview)",
                )
                logIgnoredOnce(
                    key = snapshot.key,
                    title = "Incoming Call Not Matched (${monitoredApp?.displayName ?: source.label})",
                    detail = "Saw caller '$preview' — did not match any enabled ${source.label} contact. Check Allowlist aliases/phones or use Debugger.",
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
                    startSirenServiceOrFallback(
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
        recentlyLoggedIgnoredKeys.remove(notificationKey)
        scope.launch {
            val wasActive = tracker.onCallRemoved(notificationKey)
            if (wasActive) {
                stopSirenInternal(reason = "Incoming call notification dismissed/ended")
            }
        }
    }

    fun onCellularRinging(incomingNumber: String, onComplete: () -> Unit = {}) {
        if (incomingNumber.isBlank()) {
            onComplete()
            return
        }
        scope.launch {
            try {
                val settings = getSettingsFast()
                if (!settings.masterEnabled) return@launch

                val contacts = getContactsFast()
                val match = AllowlistMatcher.findMatch(
                    candidateStrings = listOf(incomingNumber),
                    source = CallSource.CELLULAR,
                    contacts = contacts,
                )

                if (match == null) {
                    logIgnoredOnce(
                        key = "cellular:$incomingNumber",
                        title = "Cellular Call Not Matched",
                        detail = "Incoming number '$incomingNumber' did not match any enabled Cellular contact.",
                    )
                    return@launch
                }

                val cellularKey = CELLULAR_ACTIVE_KEY
                val action = tracker.onIncomingMatched(cellularKey, System.currentTimeMillis())
                if (action == CallSessionTracker.TriggerAction.START_SIREN) {
                    val toneUri = match.contact.overrideToneUri ?: settings.defaultToneUri
                    startSirenServiceOrFallback(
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
            } finally {
                onComplete()
            }
        }
    }

    fun onCellularAnsweredOrEnded(stateLabel: String, onComplete: () -> Unit = {}) {
        scope.launch {
            try {
                recentlyLoggedIgnoredKeys.removeAll { it.startsWith("cellular:") }
                val wasCellularActive = tracker.onCallRemoved(CELLULAR_ACTIVE_KEY)
                if (wasCellularActive) {
                    stopSirenInternal(reason = "Cellular call state -> $stateLabel")
                    return@launch
                }
                val currentKey = tracker.currentActiveKey()
                if (currentKey != null && stateLabel == "OFFHOOK") {
                    tracker.dismissActive(System.currentTimeMillis())
                    stopSirenInternal(reason = "Device entered OFFHOOK call state")
                }
            } finally {
                onComplete()
            }
        }
    }

    /**
     * Arms the 5-second delayed self-test INSIDE [SirenForegroundService] immediately while the
     * app is in the foreground so locking the screen during the countdown never hits Android 12+
     * background FGS restrictions.
     */
    fun armOrCancelDelayedSelfTest(delaySeconds: Int = 5) {
        if (SirenForegroundService.selfTestCountdown.value != null) {
            val cancelIntent = Intent(context, SirenForegroundService::class.java).apply {
                action = SirenForegroundService.ACTION_STOP_SIREN
                putExtra(SirenForegroundService.EXTRA_STOP_REASON, "Self-test countdown cancelled")
            }
            runCatching { context.startService(cancelIntent) }
            return
        }
        scope.launch {
            val settings = getSettingsFast()
            val testKey = "self_test_${System.currentTimeMillis()}"
            val intent = Intent(context, SirenForegroundService::class.java).apply {
                action = SirenForegroundService.ACTION_ARM_SELF_TEST
                putExtra(SirenForegroundService.EXTRA_CALL_KEY, testKey)
                putExtra(SirenForegroundService.EXTRA_CALLER_LABEL, "Self-Test Emergency Alert")
                putExtra(SirenForegroundService.EXTRA_SOURCE_LABEL, "CallPierce Self-Test")
                putExtra(SirenForegroundService.EXTRA_VOLUME_PERCENT, 85)
                putExtra(SirenForegroundService.EXTRA_TONE_URI, settings.defaultToneUri)
                putExtra(SirenForegroundService.EXTRA_SOFT_RAMP_UP, settings.softRampUp)
                putExtra(SirenForegroundService.EXTRA_VIBRATE, settings.vibrateDuringSiren)
                putExtra(
                    SirenForegroundService.EXTRA_FAILSAFE_SECONDS,
                    settings.failsafeTimeoutSeconds.coerceAtMost(30)
                )
                putExtra(SirenForegroundService.EXTRA_SELF_TEST_DELAY_SECONDS, delaySeconds)
                putExtra(SirenForegroundService.EXTRA_IS_SELF_TEST, true)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { err ->
                Log.e(TAG, "Failed to arm self-test FGS", err)
                repository.appendAuditEvent(
                    type = AuditEventType.SYSTEM,
                    title = "Self-Test Service Start Blocked",
                    detail = "${err.javaClass.simpleName}: ${err.message}",
                )
            }
        }
    }

    internal fun markSelfTestFiringFromService(callKey: String, failsafeSeconds: Int) {
        tracker.onIncomingMatched(callKey, System.currentTimeMillis())
        _activeSiren.value = ActiveSirenState(
            callKey = callKey,
            callerLabel = "Self-Test Emergency Alert",
            sourceLabel = "CallPierce Self-Test",
            startedAtMillis = System.currentTimeMillis(),
            failsafeSeconds = failsafeSeconds,
            isSelfTest = true,
        )
        scope.launch {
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
            stopFallbackPlayback()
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

    private fun startSirenServiceOrFallback(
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
        // Fast path: invoke directly on the already-running Armed Monitor Foreground Service
        // (0ms latency, 100% immune to Android 12–17 background FGS start restrictions).
        val triggeredDirectly = SirenForegroundService.triggerSirenOnRunningService(
            callKey = callKey,
            callerLabel = callerLabel,
            sourceLabel = sourceLabel,
            volumePercent = volumePercent,
            toneUri = toneUri,
            softRampUp = softRampUp,
            vibrate = vibrate,
            failsafeSeconds = failsafeSeconds,
            isSelfTest = isSelfTest,
        )
        if (triggeredDirectly) return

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
        val fgsResult = runCatching {
            ContextCompat.startForegroundService(context, intent)
        }
        if (fgsResult.isFailure) {
            val err = fgsResult.exceptionOrNull()
            Log.e(TAG, "startForegroundService failed; engaging direct USAGE_ALARM fallback", err)
            scope.launch {
                repository.appendAuditEvent(
                    type = AuditEventType.SYSTEM,
                    title = "FGS Blocked — Using Direct Alarm Fallback",
                    detail = "${err?.javaClass?.simpleName}: ${err?.message}. Ensure Battery Optimization is Unrestricted and Autostart is enabled.",
                )
            }
            startInProcessAlarmFallback(
                callerLabel = callerLabel,
                sourceLabel = sourceLabel,
                volumePercent = volumePercent,
                toneUri = toneUri,
                failsafeSeconds = failsafeSeconds,
            )
        }
    }

    private fun startInProcessAlarmFallback(
        callerLabel: String,
        sourceLabel: String,
        volumePercent: Int,
        toneUri: String?,
        failsafeSeconds: Int,
    ) {
        stopFallbackPlayback()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val restoreStore = VolumeRestoreStore(context)
        restoreStore.saveAlarmVolumeIfNotPending(am.getStreamVolume(AudioManager.STREAM_ALARM))

        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        val target = ceil(maxVol * volumePercent / 100.0).toInt().coerceIn(1, maxVol)
        runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, target, 0) }

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .build()
        runCatching { am.requestAudioFocus(focusReq) }
        fallbackFocusRequest = focusReq

        val player = createFallbackMediaPlayer(attrs, toneUri)
        if (player != null) {
            fallbackPlayer = player
            player.start()
        }

        // Post direct high-priority notification so user can tap STOP SIREN
        SirenForegroundService.ensureSirenChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val alertIntent = SirenAlertActivity.createIntent(
            context = context,
            callerLabel = callerLabel,
            sourceLabel = sourceLabel,
            failsafeSeconds = failsafeSeconds,
            isSelfTest = false,
        )
        val alertPi = PendingIntent.getActivity(
            context,
            103,
            alertIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, SirenForegroundService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_siren)
            .setContentTitle("Emergency Call: $callerLabel")
            .setContentText("$sourceLabel • Alarm fallback active • Tap to stop")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .setContentIntent(alertPi)
            .setFullScreenIntent(alertPi, true)
            .build()
        runCatching { nm.notify(SirenForegroundService.SIREN_NOTIFICATION_ID, notif) }

        fallbackTimeoutJob = scope.launch {
            delay(failsafeSeconds * 1000L)
            stopSirenInternal("Fallback alarm failsafe timeout (${failsafeSeconds}s)")
        }
    }

    private fun createFallbackMediaPlayer(attrs: AudioAttributes, toneUri: String?): MediaPlayer? {
        if (!toneUri.isNullOrBlank()) {
            runCatching {
                return MediaPlayer().apply {
                    setAudioAttributes(attrs)
                    setDataSource(context, Uri.parse(toneUri))
                    isLooping = true
                    prepare()
                }
            }
        }
        runCatching {
            val afd = context.resources.openRawResourceFd(R.raw.emergency_siren)
            return MediaPlayer().apply {
                setAudioAttributes(attrs)
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                isLooping = true
                prepare()
            }
        }
        val sysAlarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: return null
        return runCatching {
            MediaPlayer().apply {
                setAudioAttributes(attrs)
                setDataSource(context, sysAlarm)
                isLooping = true
                prepare()
            }
        }.getOrNull()
    }

    private fun stopFallbackPlayback() {
        fallbackTimeoutJob?.cancel()
        fallbackTimeoutJob = null
        val hadFallback = fallbackPlayer != null
        runCatching {
            fallbackPlayer?.let {
                if (it.isPlaying) it.stop()
                it.reset()
                it.release()
            }
        }
        fallbackPlayer = null
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fallbackFocusRequest?.let { req ->
            runCatching { am.abandonAudioFocusRequest(req) }
        }
        fallbackFocusRequest = null
        if (hadFallback) {
            VolumeRestoreStore(context).restoreAlarmVolumeIfPending(am)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.cancel(SirenForegroundService.SIREN_NOTIFICATION_ID) }
        }
    }

    private fun stopSirenInternal(reason: String) {
        stopFallbackPlayback()
        _activeSiren.value = null
        val stoppedDirectly = SirenForegroundService.stopSirenOnRunningService(reason)
        if (!stoppedDirectly) {
            val intent = Intent(context, SirenForegroundService::class.java).apply {
                action = SirenForegroundService.ACTION_STOP_SIREN
                putExtra(SirenForegroundService.EXTRA_STOP_REASON, reason)
            }
            runCatching { context.startService(intent) }
        }
        scope.launch {
            repository.appendAuditEvent(
                type = AuditEventType.SIREN_STOPPED,
                title = "Siren Stopped",
                detail = reason,
            )
        }
    }

    private fun logIgnoredOnce(key: String, title: String, detail: String) {
        if (recentlyLoggedIgnoredKeys.size > 64) {
            recentlyLoggedIgnoredKeys.clear()
        }
        if (recentlyLoggedIgnoredKeys.add(key)) {
            scope.launch {
                repository.appendAuditEvent(
                    type = AuditEventType.CALL_IGNORED,
                    title = title,
                    detail = detail,
                )
            }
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
        private const val TAG = "CallPierceCoordinator"
        private const val CELLULAR_ACTIVE_KEY = "cellular:active_incoming_call"
    }
}
