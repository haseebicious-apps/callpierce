package io.github.haseebicious.callpierce.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import io.github.haseebicious.callpierce.CallPierceApp
import io.github.haseebicious.callpierce.data.VolumeRestoreStore
import io.github.haseebicious.callpierce.detection.CallPierceNotificationListener
import io.github.haseebicious.callpierce.siren.SirenForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootAndTimeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in HANDLED_ACTIONS) return

        // Restore alarm volume if the device rebooted mid-siren
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null) {
            VolumeRestoreStore(context).restoreAlarmVolumeIfPending(am)
        }

        val app = context.applicationContext as? CallPierceApp ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val settings = app.repository.getSettings()
                if (settings.masterEnabled) {
                    val count = app.repository.getContacts().count { it.enabled }
                    SirenForegroundService.startMonitor(context, count)
                    CallPierceNotificationListener.requestRebindIfNeeded(context)
                }
                val schedule = app.repository.getSchedule()
                if (schedule.enabled) {
                    MorningUnmuteScheduler.syncSchedule(context, schedule)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
