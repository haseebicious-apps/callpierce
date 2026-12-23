package io.github.haseebicious.callpierce.siren

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.haseebicious.callpierce.CallPierceApp
import io.github.haseebicious.callpierce.detection.CallPierceNotificationListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Restarts [SirenForegroundService] in quiet Armed Monitor mode and rebinds
 * [CallPierceNotificationListener] if an aggressive OEM kills the app when swiped from Recents.
 */
class MonitorRestartReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_RESTART_MONITOR) return
        val app = context.applicationContext as? CallPierceApp ?: return
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.Default).launch {
            try {
                val settings = app.repository.getSettings()
                if (settings.masterEnabled) {
                    val enabledContacts = app.repository.getContacts().count { it.enabled }
                    SirenForegroundService.startMonitor(context, enabledContacts)
                    CallPierceNotificationListener.requestRebindIfNeeded(context)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_RESTART_MONITOR = "io.github.haseebicious.callpierce.action.RESTART_MONITOR"
    }
}
