package io.github.haseebicious.callpierce.siren

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import io.github.haseebicious.callpierce.CallPierceApp
import io.github.haseebicious.callpierce.R
import io.github.haseebicious.callpierce.data.VolumeRestoreStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * Break-Glass Alarm-Stream Siren Foreground Service.
 *
 * Uses [AudioAttributes.USAGE_ALARM] / [AudioManager.STREAM_ALARM] so incoming allowlisted calls
 * ring audibly through Silent Mode, Vibrate Mode, and standard Do Not Disturb without needing
 * root, Shizuku, or `setInterruptionFilter`.
 */
class SirenForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var audioManager: AudioManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var volumeRestoreStore: VolumeRestoreStore

    private var mediaPlayer: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var failsafeJob: Job? = null
    private var rampJob: Job? = null
    private var modePollJob: Job? = null
    private var modeChangedListener: Any? = null
    private var isSirenPlaying = false

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        volumeRestoreStore = VolumeRestoreStore(applicationContext)
        ensureSirenChannel(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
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

                startSiren(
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

            ACTION_STOP_SIREN -> {
                val reason = intent.getStringExtra(EXTRA_STOP_REASON) ?: "Stopped by user"
                stopSirenAndFinish(reason)
            }

            else -> {
                stopSirenAndFinish("Service invoked with unknown action")
            }
        }
        return START_NOT_STICKY
    }

    private fun startSiren(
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

        // If device is ALREADY in an active call (e.g. answered before service launched), abort immediately
        if (isAudioInCallMode()) {
            stopSirenAndFinish("Audio already in active call mode")
            return
        }

        val notification = buildSirenNotification(
            callKey = callKey,
            callerLabel = callerLabel,
            sourceLabel = sourceLabel,
            failsafeSeconds = failsafeSeconds,
            isSelfTest = isSelfTest,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // Bounded partial wake lock so playback never stutters with screen locked
        acquireWakeLock(timeoutMs = (failsafeSeconds + 5) * 1000L)

        // Crash-safe persistence of original alarm stream volume BEFORE raising volume
        val currentAlarmVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        volumeRestoreStore.saveAlarmVolumeIfNotPending(currentAlarmVol)

        val maxAlarmVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        val targetVol = ceil(maxAlarmVol * volumePercent / 100.0).toInt().coerceIn(1, maxAlarmVol)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
        }

        // Start MediaPlayer on USAGE_ALARM
        val player = createAlarmMediaPlayer(toneUri, softRampUp)
        if (player == null) {
            stopSirenAndFinish("Unable to initialize alarm audio player")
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

        // Monitor audio mode to immediately halt siren if user answers a VoIP/cellular call
        registerAudioModeWatchdog()

        // Hard failsafe timeout
        failsafeJob = serviceScope.launch {
            delay(failsafeSeconds * 1000L)
            stopSirenAndFinish("Hard failsafe timeout (${failsafeSeconds}s) reached")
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

    private fun createAlarmMediaPlayer(toneUriString: String?, softRampUp: Boolean): MediaPlayer? {
        val alarmAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // Try user-selected custom URI first, then fall back cleanly to bundled emergency_siren.ogg
        if (!toneUriString.isNullOrBlank()) {
            val customPlayer = runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(alarmAttributes)
                    setDataSource(this@SirenForegroundService, Uri.parse(toneUriString))
                    isLooping = true
                    prepare()
                    val initialGain = if (softRampUp) 0.15f else 1.0f
                    setVolume(initialGain, initialGain)
                }
            }.getOrNull()
            if (customPlayer != null) return customPlayer
        }

        return runCatching {
            val afd = resources.openRawResourceFd(R.raw.emergency_siren)
            MediaPlayer().apply {
                setAudioAttributes(alarmAttributes)
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                isLooping = true
                prepare()
                val initialGain = if (softRampUp) 0.15f else 1.0f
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

    private fun isAudioInCallMode(): Boolean {
        val mode = audioManager.mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun registerAudioModeWatchdog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = AudioManager.OnModeChangedListener { mode ->
                if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
                    stopSirenAndFinish("Call answered (AudioManager mode=$mode)")
                }
            }
            runCatching {
                audioManager.addOnModeChangedListener(mainExecutor, listener)
                modeChangedListener = listener
            }
        }

        // Cross-version polling safety net (covers API 26-30 and OEM audio mode quirks)
        modePollJob = serviceScope.launch {
            while (isActive && isSirenPlaying) {
                delay(350L)
                if (isAudioInCallMode()) {
                    stopSirenAndFinish("Call answered (audio mode entered active call)")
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
        stopVibration()
    }

    private fun stopSirenAndFinish(reason: String) {
        stopMediaAndJobsOnly()
        volumeRestoreStore.restoreAlarmVolumeIfPending(audioManager)
        releaseWakeLock()

        // Notify dismiss overlay activity to close if visible
        sendBroadcast(Intent(ACTION_SIREN_DISMISSED_BROADCAST).setPackage(packageName))
        (applicationContext as? CallPierceApp)?.coordinator?.markSirenStoppedFromService(reason)

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopMediaAndJobsOnly()
        volumeRestoreStore.restoreAlarmVolumeIfPending(audioManager)
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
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
            .setSilent(true) // MediaPlayer handles USAGE_ALARM audio directly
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
        const val CHANNEL_ID = "callpierce_emergency_siren"
        const val NOTIFICATION_ID = 91101
        private const val WAKE_LOCK_TAG = "CallPierce:SirenWakeLock"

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
        const val EXTRA_IS_SELF_TEST = "extra_is_self_test"
        const val EXTRA_STOP_REASON = "extra_stop_reason"

        fun ensureSirenChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing != null) return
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
