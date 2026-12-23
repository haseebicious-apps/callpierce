package io.github.haseebicious.callpierce.schedule

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import io.github.haseebicious.callpierce.CallPierceApp
import io.github.haseebicious.callpierce.model.AuditEventType
import io.github.haseebicious.callpierce.shizuku.ShizukuDndHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MorningUnmuteReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_MORNING_UNMUTE) return
        val app = context.applicationContext as? CallPierceApp ?: return
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.Default).launch {
            try {
                val config = app.repository.getSchedule()
                if (!config.enabled) return@launch

                val notes = mutableListOf<String>()
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

                // Optional power-user Shizuku step: clear manual DND (Android 15+ workaround)
                if (config.clearManualDndViaShizuku) {
                    val shizukuResult = ShizukuDndHelper.clearManualDnd(context)
                    shizukuResult.fold(
                        onSuccess = { notes.add(it) },
                        onFailure = { err ->
                            notes.add("Shizuku DND clear skipped: ${err.message}")
                        }
                    )
                }

                // Un-mute Ringer and Notification streams (requires ACCESS_NOTIFICATION_POLICY if DND active)
                if (nm.isNotificationPolicyAccessGranted) {
                    runCatching {
                        am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                        val maxRing = am.getStreamMaxVolume(AudioManager.STREAM_RING)
                        val targetRing = (maxRing * config.ringerVolumePercent / 100.0)
                            .roundToInt().coerceIn(0, maxRing)
                        am.setStreamVolume(AudioManager.STREAM_RING, targetRing, 0)

                        val maxNotif = am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION)
                        val targetNotif = (maxNotif * config.notificationVolumePercent / 100.0)
                            .roundToInt().coerceIn(0, maxNotif)
                        am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, targetNotif, 0)
                        notes.add("Ringer set to ${config.ringerVolumePercent}%, Notifications to ${config.notificationVolumePercent}%.")
                    }.onFailure { err ->
                        notes.add("Volume un-mute failed: ${err.message}")
                    }
                } else {
                    notes.add("Skipped ringer un-mute: DND Policy Access not granted.")
                }

                app.repository.appendAuditEvent(
                    type = AuditEventType.MORNING_UNMUTE,
                    title = "Scheduled Morning Un-Mute Executed",
                    detail = notes.joinToString(" "),
                )

                // Schedule the next occurrence
                MorningUnmuteScheduler.syncSchedule(context, config)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_MORNING_UNMUTE = "io.github.haseebicious.callpierce.action.MORNING_UNMUTE"
    }
}
