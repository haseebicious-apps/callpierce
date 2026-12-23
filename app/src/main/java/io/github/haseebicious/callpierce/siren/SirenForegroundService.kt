package io.github.haseebicious.callpierce.siren

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.haseebicious.callpierce.CallPierceApp
import io.github.haseebicious.callpierce.MainActivity
import io.github.haseebicious.callpierce.R
import io.github.haseebicious.callpierce.data.VolumeRestoreStore
import io.github.haseebicious.callpierce.detection.CallPierceNotificationListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * Unified 24/7 Armed Monitor + Break-Glass Alarm-Stream Siren Foreground Service.
 *
 * 1. When CallPierce protection is enabled, runs as a quiet `START_STICKY` foreground guard
 *    (`stopWithTask="false"`, `IMPORTANCE_MIN` silent notification) so swiping CallPierce out
 *    of Recents does NOT kill call detection or trigger Android 12–17 background FGS blocks.
 * 2. When an allowlisted emergency call arrives, fires [AudioAttributes.USAGE_ALARM] audio,
 *    vibration, WakeLock, and the high-priority `STOP SIREN` lock-screen alert directly inside
 *    this already-running foreground service — zero background-FGS start failure.
 * 3. When the siren stops, cleanly restores `STREAM_ALARM` volume and returns to quiet Armed
 *    Monitor mode rather than terminating protection.
 */
class SirenForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var audioManager: AudioManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var volumeRestoreStore: VolumeRestoreStore

    private var mediaPlayer: MediaPlayer? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var failsafeJob: Job? = null
    private var rampJob: Job? = null
    private var modePollJob: Job? = null
    private var selfTestDelayJob: Job? = null
    private var modeChangedListener: Any? = null

    private var isSirenPlaying = false
    private var initialAudioMode: Int = AudioManager.MODE_NORMAL
    private var keepMonitoringWhenIdle = true
    private var monitoredContactCount = 0

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        volumeRestoreStore = VolumeRestoreStore(applicationContext)
        ensureMonitorChannel(this)
        ensureSirenChannel(this)
        activeInstance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Null intent => Android restarted this START_STICKY service after low-memory / OEM kill
        if (intent == null) {
            keepMonitoringWhenIdle = true
            enterMonitorForeground()
            refreshContactCountAndNotification()
            CallPierceNotificationListener.requestRebindIfNeeded(applicationContext)
            return START_STICKY
        }

        when (intent.action) {
            ACTION_START_MONITOR -> {
                keepMonitoringWhenIdle = true
                if (intent.hasExtra(EXTRA_CONTACT_COUNT)) {
                    monitoredContactCount = intent.getIntExtra(EXTRA_CONTACT_COUNT, monitoredContactCount)
                }
                enterMonitorForeground()
                if (!intent.hasExtra(EXTRA_CONTACT_COUNT)) {
                    refreshContactCountAndNotification()
                }
                return START_STICKY
            }

            ACTION_STOP_MONITOR -> {
                keepMonitoringWhenIdle = false
                stopSirenAndMaybeShutdown("Protection paused by user")
                return START_NOT_STICKY
            }

            ACTION_ARM_SELF_TEST -> {
                val callKey = intent.getStringExtra(EXTRA_CALL_KEY).orEmpty()
                val callerLabel = intent.getStringExtra(EXTRA_CALLER_LABEL) ?: "Self-Test Emergency Alert"
                val sourceLabel = intent.getStringExtra(EXTRA_SOURCE_LABEL) ?: "CallPierce Self-Test"
                val volumePercent = intent.getIntExtra(EXTRA_VOLUME_PERCENT, 85).coerceIn(30, 100)
                val toneUri = intent.getStringExtra(EXTRA_TONE_URI)
                val softRampUp = intent.getBooleanExtra(EXTRA_SOFT_RAMP_UP, false)
                val vibrate = intent.getBooleanExtra(EXTRA_VIBRATE, true)
                val failsafeSeconds = intent.getIntExtra(EXTRA_FAILSAFE_SECONDS, 30).coerceIn(10, 180)
                val delaySeconds = intent.getIntExtra(EXTRA_SELF_TEST_DELAY_SECONDS, 5).coerceIn(1, 30)

                armDelayedSelfTest(
                    callKey = callKey,
                    callerLabel = callerLabel,
                    sourceLabel = sourceLabel,
                    volumePercent = volumePercent,
                    toneUri = toneUri,
                    softRampUp = softRampUp,
                    vibrate = vibrate,
                    failsafeSeconds = failsafeSeconds,
                    delaySeconds = delaySeconds,
                )
                return START_STICKY
            }

            ACTION_START_SIREN -> {
                val callKey = intent.getStringExtra(EXTRA_CALL_KEY).orEmpty()
                val callerLabel = intent.getStringExtra(EXTRA_CALLER_LABEL) ?: "Emergency Contact"
                val sourceLabel = intent.getStringExtra(EXTRA_SOURCE_LABEL) ?: "Incoming Call"
                val volumePercent = intent.getIntExtra(EXTRA_VOLUME_PERCENT, 100).coerceIn(30, 100)
                val toneUri = intent.getStringExtra(EXTRA_TONE_URI)
                val softRampUp = intent.getBooleanExtra(EXTRA_SOFT_RAMP_UP, false)
                val vibrate = intent.getBooleanExtra(EXTRA_VIBRATE, true)
                val failsafeSeconds = intent.getIntExtra(EXTRA_FAILSAFE_SECONDS, 45).coerceIn(10, 180)
                val isSelfTest = intent.getBooleanExtra(EXTRA_IS_SELF_TEST, false)

                startSirenInternal(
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
                return START_STICKY
            }

            ACTION_STOP_SIREN -> {
                val reason = intent.getStringExtra(EXTRA_STOP_REASON) ?: "Stopped by user"
                stopSirenAndMaybeShutdown(reason)
                return if (keepMonitoringWhenIdle) START_STICKY else START_NOT_STICKY
            }

            else -> {
                enterMonitorForeground()
                return START_STICKY
            }
        }
    }

    /**
     * Called right before Android / OEM removes the app's task when the user swipes CallPierce up
     * in Recents. Schedules an immediate resurrection alarm AND requests NotificationListener rebind
     * so protection never drops even on aggressive OEM ROMs (HyperOS/MIUI/ColorOS/OneUI).
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!keepMonitoringWhenIdle) return

        CallPierceNotificationListener.requestRebindIfNeeded(applicationContext)
        scheduleMonitorResurrection(applicationContext, delayMs = 1200L)
    }

    private fun refreshContactCountAndNotification() {
        val app = applicationContext as? CallPierceApp ?: return
        serviceScope.launch(Dispatchers.Default) {
            val settings = app.repository.getSettings()
            keepMonitoringWhenIdle = settings.masterEnabled
            if (!settings.masterEnabled) {
                serviceScope.launch(Dispatchers.Main.immediate) {
                    if (!isSirenPlaying) {
                        shutdownServiceCompletely()
                    }
                }
                return@launch
            }
            val count = app.repository.getContacts().count { it.enabled }
            monitoredContactCount = count
            serviceScope.launch(Dispatchers.Main.immediate) {
                notificationManager.notify(MONITOR_NOTIFICATION_ID, buildMonitorNotification(count))
            }
        }
    }

    private fun enterMonitorForeground() {
        val monitorNotif = buildMonitorNotification(monitoredContactCount)
        startForegroundMonitorCompat(monitorNotif)
        _isMonitorRunning.value = true
    }

    private fun startForegroundMonitorCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                MONITOR_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                MONITOR_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(MONITOR_NOTIFICATION_ID, notification)
        }
    }

    private fun armDelayedSelfTest(
        callKey: String,
        callerLabel: String,
        sourceLabel: String,
        volumePercent: Int,
        toneUri: String?,
        softRampUp: Boolean,
        vibrate: Boolean,
        failsafeSeconds: Int,
        delaySeconds: Int,
    ) {
        stopMediaAndJobsOnly()
        enterMonitorForeground()
        acquireWakeLock(timeoutMs = (delaySeconds + failsafeSeconds + 10) * 1000L)

        notificationManager.notify(SIREN_NOTIFICATION_ID, buildArmedCountdownNotification(delaySeconds))

        selfTestDelayJob = serviceScope.launch {
            for (sec in delaySeconds downTo 1) {
                _selfTestCountdown.value = sec
                notificationManager.notify(SIREN_NOTIFICATION_ID, buildArmedCountdownNotification(sec))
                delay(1000L)
            }
            _selfTestCountdown.value = null
            (applicationContext as? CallPierceApp)?.coordinator?.markSelfTestFiringFromService(
                callKey = callKey,
                failsafeSeconds = failsafeSeconds,
            )
            startSirenInternal(
                callKey = callKey,
                callerLabel = callerLabel,
                sourceLabel = sourceLabel,
                volumePercent = volumePercent,
                toneUri = toneUri,
                softRampUp = softRampUp,
                vibrate = vibrate,
                failsafeSeconds = failsafeSeconds,
                isSelfTest = true,
            )
        }
    }

    internal fun startSirenFromLiveProcess(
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
        serviceScope.launch(Dispatchers.Main.immediate) {
            startSirenInternal(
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
        }
    }

    internal fun stopSirenFromLiveProcess(reason: String) {
        serviceScope.launch(Dispatchers.Main.immediate) {
            stopSirenAndMaybeShutdown(reason)
        }
    }

    private fun startSirenInternal(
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
        // Stop any existing playback cleanly without losing pending original volume
        stopMediaAndJobsOnly()

        // Ensure foreground monitor notification is active so OS never kills/blocks us
        enterMonitorForeground()

        initialAudioMode = audioManager.mode

        // Only abort immediately if a cellular call is ALREADY answered (MODE_IN_CALL).
        // Do NOT abort on MODE_IN_COMMUNICATION at startup because VoIP apps (WhatsApp, Google Meet)
        // and Bluetooth headsets frequently pre-warm MODE_IN_COMMUNICATION while the call is still ringing.
        if (!isSelfTest && initialAudioMode == AudioManager.MODE_IN_CALL) {
            stopSirenAndMaybeShutdown("Cellular call already answered (MODE_IN_CALL)")
            return
        }

        // Post high-priority STOP SIREN notification (with fullScreenIntent over lock screen)
        val sirenNotification = buildSirenNotification(
            callKey = callKey,
            callerLabel = callerLabel,
            sourceLabel = sourceLabel,
            failsafeSeconds = failsafeSeconds,
            isSelfTest = isSelfTest,
        )
        notificationManager.notify(SIREN_NOTIFICATION_ID, sirenNotification)

        // Bounded partial wake lock so playback never stutters with screen locked
        acquireWakeLock(timeoutMs = (failsafeSeconds + 5) * 1000L)

        // Crash-safe persistence of original alarm stream volume BEFORE raising volume
        val currentAlarmVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        volumeRestoreStore.saveAlarmVolumeIfNotPending(currentAlarmVol)

        val maxAlarmVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        val targetVol = ceil(maxAlarmVol * volumePercent / 100.0).toInt().coerceIn(1, maxAlarmVol)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
        }.onFailure { err ->
            Log.w(TAG, "Failed to adjust STREAM_ALARM volume", err)
        }

        val alarmAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // Request transient alarm audio focus so Android routes alarm audio reliably even while
        // Telecom/VoIP holds ringtone audio focus
        requestAlarmAudioFocus(alarmAttributes)

        // Start MediaPlayer on USAGE_ALARM
        val player = createAlarmMediaPlayer(alarmAttributes, toneUri, softRampUp)
        if (player == null) {
            stopSirenAndMaybeShutdown("Unable to initialize alarm audio player")
            return
        }
        mediaPlayer = player
        isSirenPlaying = true
        player.start()

        if (softRampUp) {
            rampJob = serviceScope.launch {
                val steps = 15
                val stepDelayMs = 3000L / steps
                for (step in 1..steps) {
                    val gain = 0.15f + (0.85f * step / steps)
                    runCatching { mediaPlayer?.setVolume(gain, gain) }
                    delay(stepDelayMs)
                }
            }
        }

        if (vibrate) {
            startAlarmVibration()
        }

        // Monitor audio mode to immediately halt siren if user answers a call
        if (!isSelfTest) {
            registerAudioModeWatchdog()
        }

        // Hard failsafe timeout
        failsafeJob = serviceScope.launch {
            delay(failsafeSeconds * 1000L)
            stopSirenAndMaybeShutdown("Hard failsafe timeout (${failsafeSeconds}s) reached")
        }

        // Launch full-screen alert overlay directly as well if full-screen intent is permitted
        val canFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            notificationManager.canUseFullScreenIntent()
        } else {
            true
        }
        if (canFullScreen) {
            runCatching {
                startActivity(
                    SirenAlertActivity.createIntent(
                        context = this,
                        callerLabel = callerLabel,
                        sourceLabel = sourceLabel,
                        failsafeSeconds = failsafeSeconds,
                        isSelfTest = isSelfTest,
                    )
                )
            }
        }
    }

    private fun requestAlarmAudioFocus(alarmAttributes: AudioAttributes) {
        abandonAlarmAudioFocus()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(alarmAttributes)
            .setAcceptsDelayedFocusGain(false)
            .build()
        runCatching {
            audioManager.requestAudioFocus(request)
            audioFocusRequest = request
        }
    }

    private fun abandonAlarmAudioFocus() {
        audioFocusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        audioFocusRequest = null
    }

    private fun createAlarmMediaPlayer(
        alarmAttributes: AudioAttributes,
        toneUriString: String?,
        softRampUp: Boolean,
    ): MediaPlayer? {
        val initialGain = if (softRampUp) 0.15f else 1.0f

        if (!toneUriString.isNullOrBlank()) {
            val customPlayer = runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(alarmAttributes)
                    setDataSource(this@SirenForegroundService, Uri.parse(toneUriString))
                    isLooping = true
                    prepare()
                    setVolume(initialGain, initialGain)
                }
            }.onFailure { err ->
                Log.w(TAG, "Custom tone failed, falling back to built-in siren", err)
            }.getOrNull()
            if (customPlayer != null) return customPlayer
        }

        val bundledPlayer = runCatching {
            val afd = resources.openRawResourceFd(R.raw.emergency_siren)
            MediaPlayer().apply {
                setAudioAttributes(alarmAttributes)
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                isLooping = true
                prepare()
                setVolume(initialGain, initialGain)
            }
        }.onFailure { err ->
            Log.e(TAG, "Bundled emergency_siren.ogg failed, falling back to system alarm", err)
        }.getOrNull()
        if (bundledPlayer != null) return bundledPlayer

        val systemAlarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return null
        return runCatching {
            MediaPlayer().apply {
                setAudioAttributes(alarmAttributes)
                setDataSource(this@SirenForegroundService, systemAlarmUri)
                isLooping = true
                prepare()
                setVolume(initialGain, initialGain)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun startAlarmVibration() {
        val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (!vibrator.hasVibrator()) return

        val timings = longArrayOf(0, 450, 200, 450, 200, 650, 450)
        val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255, 0)
        val effect = VibrationEffect.createWaveform(timings, amplitudes, 0)

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                vibrator.vibrate(effect, audioAttrs)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun stopVibration() {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        runCatching { vibrator?.cancel() }
    }

    private fun shouldStopForAudioMode(mode: Int): Boolean {
        if (mode == AudioManager.MODE_IN_CALL) return true
        if (mode == AudioManager.MODE_IN_COMMUNICATION &&
            initialAudioMode != AudioManager.MODE_IN_COMMUNICATION
        ) {
            return true
        }
        return false
    }

    private fun registerAudioModeWatchdog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = AudioManager.OnModeChangedListener { mode ->
                if (shouldStopForAudioMode(mode)) {
                    stopSirenAndMaybeShutdown("Call answered (AudioManager mode=$mode)")
                }
            }
            runCatching {
                audioManager.addOnModeChangedListener(mainExecutor, listener)
                modeChangedListener = listener
            }
        }

        modePollJob = serviceScope.launch {
            while (isActive && isSirenPlaying) {
                delay(350L)
                val mode = audioManager.mode
                if (shouldStopForAudioMode(mode)) {
                    stopSirenAndMaybeShutdown("Call answered (audio mode transitioned to $mode)")
                    break
                }
            }
        }
    }

    private fun unregisterAudioModeWatchdog() {
        modePollJob?.cancel()
        modePollJob = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = modeChangedListener as? AudioManager.OnModeChangedListener
            if (listener != null) {
                runCatching { audioManager.removeOnModeChangedListener(listener) }
            }
            modeChangedListener = null
        }
    }

    private fun acquireWakeLock(timeoutMs: Long) {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
            setReferenceCounted(false)
            acquire(timeoutMs)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun stopMediaAndJobsOnly() {
        isSirenPlaying = false
        selfTestDelayJob?.cancel()
        selfTestDelayJob = null
        _selfTestCountdown.value = null
        failsafeJob?.cancel()
        failsafeJob = null
        rampJob?.cancel()
        rampJob = null
        unregisterAudioModeWatchdog()
        runCatching {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.reset()
                it.release()
            }
        }
        mediaPlayer = null
        abandonAlarmAudioFocus()
        stopVibration()
    }

    private fun stopSirenAndMaybeShutdown(reason: String) {
        stopMediaAndJobsOnly()
        volumeRestoreStore.restoreAlarmVolumeIfPending(audioManager)
        releaseWakeLock()

        notificationManager.cancel(SIREN_NOTIFICATION_ID)
        sendBroadcast(Intent(ACTION_SIREN_DISMISSED_BROADCAST).setPackage(packageName))
        (applicationContext as? CallPierceApp)?.coordinator?.markSirenStoppedFromService(reason)

        if (keepMonitoringWhenIdle) {
            // Stay alive in quiet Armed Monitor mode so future calls work reliably after swiping from Recents
            enterMonitorForeground()
        } else {
            shutdownServiceCompletely()
        }
    }

    private fun shutdownServiceCompletely() {
        _isMonitorRunning.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        _isMonitorRunning.value = false
        stopMediaAndJobsOnly()
        volumeRestoreStore.restoreAlarmVolumeIfPending(audioManager)
        releaseWakeLock()
        notificationManager.cancel(SIREN_NOTIFICATION_ID)
        serviceScope.cancel()
        if (keepMonitoringWhenIdle) {
            scheduleMonitorResurrection(applicationContext, delayMs = 1500L)
        }
        super.onDestroy()
    }

    private fun buildMonitorNotification(contactCount: Int): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPi = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val subtitle = if (contactCount == 1) {
            "Monitoring 1 emergency contact • Survives Recents swipe"
        } else {
            "Monitoring $contactCount emergency contacts • Survives Recents swipe"
        }
        return NotificationCompat.Builder(this, MONITOR_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_siren)
            .setContentTitle("CallPierce Armed")
            .setContentText(subtitle)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openAppPi)
            .build()
    }

    private fun buildArmedCountdownNotification(secondsRemaining: Int): Notification {
        val cancelIntent = Intent(this, SirenForegroundService::class.java).apply {
            action = ACTION_STOP_SIREN
            putExtra(EXTRA_STOP_REASON, "Self-test cancelled from notification")
        }
        val cancelPi = PendingIntent.getService(
            this,
            104,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_siren)
            .setContentTitle("CallPierce Self-Test Armed (${secondsRemaining}s)")
            .setContentText("Switch to Silent/DND & lock screen now — alarm will fire in ${secondsRemaining}s")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "CANCEL", cancelPi)
            .build()
    }

    private fun buildSirenNotification(
        callKey: String,
        callerLabel: String,
        sourceLabel: String,
        failsafeSeconds: Int,
        isSelfTest: Boolean,
    ): Notification {
        val stopIntent = Intent(this, SirenForegroundService::class.java).apply {
            action = ACTION_STOP_SIREN
            putExtra(EXTRA_STOP_REASON, "Stopped from notification button")
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val alertIntent = SirenAlertActivity.createIntent(
            context = this,
            callerLabel = callerLabel,
            sourceLabel = sourceLabel,
            failsafeSeconds = failsafeSeconds,
            isSelfTest = isSelfTest,
        )
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            102,
            alertIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_siren)
            .setContentTitle(if (isSelfTest) "CallPierce Self-Test Siren" else "Emergency Call: $callerLabel")
            .setContentText("$sourceLabel • Alarm stream active • Tap STOP SIREN")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSilent(true)
            .setContentIntent(fullScreenPendingIntent)
            .addAction(0, "STOP SIREN", stopPendingIntent)

        val canFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            notificationManager.canUseFullScreenIntent()
        } else {
            true
        }
        if (canFullScreen) {
            builder.setFullScreenIntent(fullScreenPendingIntent, true)
        }

        return builder.build()
    }

    companion object {
        private const val TAG = "CallPierceSiren"
        const val MONITOR_CHANNEL_ID = "callpierce_monitor_guard"
        const val CHANNEL_ID = "callpierce_emergency_siren"
        const val MONITOR_NOTIFICATION_ID = 91100
        const val SIREN_NOTIFICATION_ID = 91101
        private const val WAKE_LOCK_TAG = "CallPierce:SirenWakeLock"
        private const val RESTART_ALARM_REQUEST_CODE = 91199

        @Volatile
        private var activeInstance: SirenForegroundService? = null

        private val _isMonitorRunning = MutableStateFlow(false)
        val isMonitorRunning: StateFlow<Boolean> = _isMonitorRunning.asStateFlow()

        private val _selfTestCountdown = MutableStateFlow<Int?>(null)
        val selfTestCountdown: StateFlow<Int?> = _selfTestCountdown.asStateFlow()

        const val ACTION_START_MONITOR = "io.github.haseebicious.callpierce.action.START_MONITOR"
        const val ACTION_STOP_MONITOR = "io.github.haseebicious.callpierce.action.STOP_MONITOR"
        const val ACTION_ARM_SELF_TEST = "io.github.haseebicious.callpierce.action.ARM_SELF_TEST"
        const val ACTION_START_SIREN = "io.github.haseebicious.callpierce.action.START_SIREN"
        const val ACTION_STOP_SIREN = "io.github.haseebicious.callpierce.action.STOP_SIREN"
        const val ACTION_SIREN_DISMISSED_BROADCAST =
            "io.github.haseebicious.callpierce.action.SIREN_DISMISSED"

        const val EXTRA_CALL_KEY = "extra_call_key"
        const val EXTRA_CALLER_LABEL = "extra_caller_label"
        const val EXTRA_SOURCE_LABEL = "extra_source_label"
        const val EXTRA_VOLUME_PERCENT = "extra_volume_percent"
        const val EXTRA_TONE_URI = "extra_tone_uri"
        const val EXTRA_SOFT_RAMP_UP = "extra_soft_ramp_up"
        const val EXTRA_VIBRATE = "extra_vibrate"
        const val EXTRA_FAILSAFE_SECONDS = "extra_failsafe_seconds"
        const val EXTRA_SELF_TEST_DELAY_SECONDS = "extra_self_test_delay_seconds"
        const val EXTRA_IS_SELF_TEST = "extra_is_self_test"
        const val EXTRA_STOP_REASON = "extra_stop_reason"
        const val EXTRA_CONTACT_COUNT = "extra_contact_count"

        fun triggerSirenOnRunningService(
            callKey: String,
            callerLabel: String,
            sourceLabel: String,
            volumePercent: Int,
            toneUri: String?,
            softRampUp: Boolean,
            vibrate: Boolean,
            failsafeSeconds: Int,
            isSelfTest: Boolean,
        ): Boolean {
            val instance = activeInstance ?: return false
            instance.startSirenFromLiveProcess(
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
            return true
        }

        fun stopSirenOnRunningService(reason: String): Boolean {
            val instance = activeInstance ?: return false
            instance.stopSirenFromLiveProcess(reason)
            return true
        }

        fun startMonitor(context: Context, contactCount: Int? = null): Boolean {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SirenForegroundService::class.java).apply {
                action = ACTION_START_MONITOR
                if (contactCount != null) putExtra(EXTRA_CONTACT_COUNT, contactCount)
            }
            return runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
                true
            }.onFailure { err ->
                Log.w(TAG, "Unable to start Armed Monitor FGS from background", err)
            }.getOrDefault(false)
        }

        fun stopMonitor(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SirenForegroundService::class.java).apply {
                action = ACTION_STOP_MONITOR
            }
            runCatching { appCtx.startService(intent) }
        }

        fun scheduleMonitorResurrection(context: Context, delayMs: Long = 1200L) {
            val appCtx = context.applicationContext
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val restartIntent = Intent(appCtx, MonitorRestartReceiver::class.java).apply {
                action = MonitorRestartReceiver.ACTION_RESTART_MONITOR
            }
            val pi = PendingIntent.getBroadcast(
                appCtx,
                RESTART_ALARM_REQUEST_CODE,
                restartIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            }
        }

        fun ensureMonitorChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(MONITOR_CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                MONITOR_CHANNEL_ID,
                "Background Protection Guard",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "Quiet low-priority status keeping CallPierce active even after swiping the app out of Recents."
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            nm.createNotificationChannel(channel)
        }

        fun ensureSirenChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Emergency Break-Glass Siren",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "High-priority controls to stop an active emergency call siren."
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }
}
