package io.github.haseebicious.callpierce.data

import android.content.Context
import android.media.AudioManager

/**
 * Crash-safe synchronous SharedPreferences store used to guarantee that
 * STREAM_ALARM volume is always restored even if the process is killed
 * mid-siren by the OS or OEM battery killer.
 */
class VolumeRestoreStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun saveAlarmVolumeIfNotPending(currentAlarmVolume: Int) {
        if (!prefs.getBoolean(KEY_HAS_PENDING_RESTORE, false)) {
            prefs.edit()
                .putInt(KEY_SAVED_ALARM_VOLUME, currentAlarmVolume)
                .putBoolean(KEY_HAS_PENDING_RESTORE, true)
                .commit()
        }
    }

    @Synchronized
    fun restoreAlarmVolumeIfPending(audioManager: AudioManager): Boolean {
        if (!prefs.getBoolean(KEY_HAS_PENDING_RESTORE, false)) return false
        val saved = prefs.getInt(KEY_SAVED_ALARM_VOLUME, -1)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        if (saved in 0..maxVol) {
            runCatching {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, saved, 0)
            }
        }
        prefs.edit()
            .putBoolean(KEY_HAS_PENDING_RESTORE, false)
            .remove(KEY_SAVED_ALARM_VOLUME)
            .commit()
        return true
    }

    @Synchronized
    fun hasPendingRestore(): Boolean = prefs.getBoolean(KEY_HAS_PENDING_RESTORE, false)

    companion object {
        private const val PREFS_NAME = "callpierce_volume_restore"
        private const val KEY_SAVED_ALARM_VOLUME = "saved_alarm_volume"
        private const val KEY_HAS_PENDING_RESTORE = "has_pending_restore"
    }
}
