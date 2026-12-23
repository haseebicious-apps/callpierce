package io.github.haseebicious.callpierce

import android.app.Application
import android.content.Context
import android.media.AudioManager
import io.github.haseebicious.callpierce.data.CallPierceRepository
import io.github.haseebicious.callpierce.data.VolumeRestoreStore
import io.github.haseebicious.callpierce.detection.EmergencyCallCoordinator
import io.github.haseebicious.callpierce.detection.TelephonyCallMonitor
import io.github.haseebicious.callpierce.schedule.MorningUnmuteScheduler
import io.github.haseebicious.callpierce.siren.SirenForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CallPierceApp : Application() {

    lateinit var repository: CallPierceRepository
        private set

    lateinit var coordinator: EmergencyCallCoordinator
        private set

    lateinit var telephonyMonitor: TelephonyCallMonitor
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        repository = CallPierceRepository(this)
        coordinator = EmergencyCallCoordinator(this, repository)
        telephonyMonitor = TelephonyCallMonitor(this, coordinator)

        SirenForegroundService.ensureMonitorChannel(this)
        SirenForegroundService.ensureSirenChannel(this)

        // Crash-safe alarm volume restoration if previous process died mid-siren
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null) {
            VolumeRestoreStore(this).restoreAlarmVolumeIfPending(am)
        }

        // Register optional API 31+ TelephonyCallback if permission is already granted
        telephonyMonitor.registerIfPermitted()

        // Ensure persistent Armed Monitor guard & optional morning schedule stay synced
        appScope.launch {
            val settings = repository.getSettings()
            if (settings.masterEnabled) {
                val count = repository.getContacts().count { it.enabled }
                SirenForegroundService.startMonitor(this@CallPierceApp, count)
            }
            val schedule = repository.getSchedule()
            if (schedule.enabled) {
                MorningUnmuteScheduler.syncSchedule(this@CallPierceApp, schedule)
            }
        }
    }
}
