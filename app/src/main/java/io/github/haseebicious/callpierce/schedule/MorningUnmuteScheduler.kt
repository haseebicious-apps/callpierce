package io.github.haseebicious.callpierce.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.haseebicious.callpierce.MainActivity
import io.github.haseebicious.callpierce.model.ScheduleConfig
import java.util.Calendar

/**
 * Schedules the optional Morning Un-Mute alarm using [AlarmManager.setAlarmClock]
 * so it remains immune to Android Doze mode.
 */
object MorningUnmuteScheduler {

    private const val REQUEST_CODE_ALARM = 9201
    private const val REQUEST_CODE_SHOW = 9202

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return am.canScheduleExactAlarms()
    }

    /**
     * Computes the next trigger timestamp (in millis) matching [config.daysOfWeek], [config.hour], [config.minute].
     * Returns null if disabled or no days selected.
     */
    fun computeNextTriggerMillis(
        config: ScheduleConfig,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long? {
        if (!config.enabled || config.daysOfWeek.isEmpty()) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        for (offsetDays in 0..7) {
            val candidate = (cal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, offsetDays)
                set(Calendar.HOUR_OF_DAY, config.hour.coerceIn(0, 23))
                set(Calendar.MINUTE, config.minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val dayOfWeek = candidate.get(Calendar.DAY_OF_WEEK)
            if (dayOfWeek in config.daysOfWeek && candidate.timeInMillis > nowMillis + 1000L) {
                return candidate.timeInMillis
            }
        }
        return null
    }

    fun syncSchedule(context: Context, config: ScheduleConfig): Long? {
        cancel(context)
        if (!config.enabled || config.daysOfWeek.isEmpty()) return null
        if (!canScheduleExactAlarms(context)) return null

        val nextMillis = computeNextTriggerMillis(config) ?: return null
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val showIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_SHOW,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val alarmPendingIntent = buildAlarmPendingIntent(context)

        val info = AlarmManager.AlarmClockInfo(nextMillis, showIntent)
        runCatching {
            alarmManager.setAlarmClock(info, alarmPendingIntent)
        }
        return nextMillis
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildAlarmPendingIntent(context))
    }

    private fun buildAlarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MorningUnmuteReceiver::class.java).apply {
            action = MorningUnmuteReceiver.ACTION_MORNING_UNMUTE
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_ALARM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
