package io.github.haseebicious.callpierce.health

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.haseebicious.callpierce.detection.CallPierceNotificationListener
import io.github.haseebicious.callpierce.siren.SirenForegroundService

enum class CheckSeverity {
    OK,
    WARNING,
    CRITICAL,
    OPTIONAL,
}

data class HealthCheckItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val severity: CheckSeverity,
    val actionLabel: String?,
    val secondaryActionLabel: String? = null,
)

data class OemGuidance(
    val manufacturerLabel: String,
    val title: String,
    val steps: List<String>,
)

data class SystemHealthReport(
    val items: List<HealthCheckItem>,
    val dndTotalSilenceOrAlarmsBlockedWarning: String?,
    val oemGuidance: OemGuidance?,
    val isReadyForCoreProtection: Boolean,
)

object SystemHealthChecker {

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val expected = ComponentName(context, CallPierceNotificationListener::class.java)
            .flattenToString()
        val shortExpected = ComponentName(context, CallPierceNotificationListener::class.java)
            .flattenToShortString()
        return enabled.split(':').any { it.equals(expected, true) || it.equals(shortExpected, true) }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun hasPhoneAndCallLogAccess(context: Context): Boolean {
        val phone = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val callLog = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED
        return phone && callLog
    }

    fun hasPostNotificationsPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun hasTelephonyHardware(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    fun evaluate(context: Context): SystemHealthReport {
        SirenForegroundService.ensureMonitorChannel(context)
        SirenForegroundService.ensureSirenChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val items = mutableListOf<HealthCheckItem>()

        // 0. 24/7 Background Protection Guard (survives swiping CallPierce out of Recents)
        val monitorRunning = SirenForegroundService.isMonitorRunning.value
        items += if (monitorRunning) {
            HealthCheckItem(
                id = "background_guard",
                title = "24/7 Background Guard Active",
                subtitle = "Running as a quiet sticky foreground guard so emergency calls still ring even after swiping CallPierce from Recents.",
                severity = CheckSeverity.OK,
                actionLabel = "Notification Style",
            )
        } else {
            HealthCheckItem(
                id = "background_guard",
                title = "24/7 Background Guard Stopped",
                subtitle = "Start the quiet background guard so CallPierce stays alive even if you swipe it out of Recents.",
                severity = CheckSeverity.WARNING,
                actionLabel = "Start Guard",
            )
        }

        // 1. Notification Access
        val listenerEnabled = isNotificationListenerEnabled(context)
        val listenerBound = CallPierceNotificationListener.isListenerConnected.value
        if (listenerEnabled && !listenerBound) {
            CallPierceNotificationListener.requestRebindIfNeeded(context)
        }
        items += when {
            listenerEnabled && listenerBound -> HealthCheckItem(
                id = "notification_access",
                title = "Notification Access",
                subtitle = "Enabled and actively listening for Google Meet, WhatsApp, Telegram, Signal, and dialer calls.",
                severity = CheckSeverity.OK,
                actionLabel = null,
            )
            listenerEnabled -> HealthCheckItem(
                id = "notification_access",
                title = "Notification Access (Rebinding)",
                subtitle = "Enabled in Settings, waiting for Android to rebind the listener. Tap Force Rebind or toggle off/on in Settings.",
                severity = CheckSeverity.WARNING,
                actionLabel = "Force Rebind",
                secondaryActionLabel = "Open Settings",
            )
            else -> HealthCheckItem(
                id = "notification_access",
                title = "Notification Access Required",
                subtitle = "Required to detect Google Meet, WhatsApp, Telegram, Signal, and dialer calls while muted.",
                severity = CheckSeverity.CRITICAL,
                actionLabel = "Grant Access",
            )
        }

        // 2. DND Alarm Bypass Check
        var dndWarning: String? = null
        val currentFilter = runCatching { nm.currentInterruptionFilter }
            .getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)

        if (currentFilter == NotificationManager.INTERRUPTION_FILTER_NONE) {
            dndWarning = "Your phone is currently in 'Total Silence' DND mode. Android suppresses even Alarm audio in Total Silence — switch DND to Priority mode with Alarms allowed."
            items += HealthCheckItem(
                id = "dnd_alarm_bypass",
                title = "DND Total Silence Active",
                subtitle = dndWarning,
                severity = CheckSeverity.WARNING,
                actionLabel = "DND Settings",
            )
        } else if (nm.isNotificationPolicyAccessGranted) {
            val policy = runCatching { nm.notificationPolicy }.getOrNull()
            val alarmsAllowed = policy == null ||
                (policy.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS) != 0
            if (!alarmsAllowed) {
                dndWarning = "Your Do Not Disturb settings currently block Alarms. CallPierce uses Android's Alarm stream — allow Alarms in DND settings so emergency calls can ring through."
                items += HealthCheckItem(
                    id = "dnd_alarm_bypass",
                    title = "DND Blocks Alarm Audio",
                    subtitle = dndWarning,
                    severity = CheckSeverity.WARNING,
                    actionLabel = "Fix DND",
                )
            } else {
                items += HealthCheckItem(
                    id = "dnd_alarm_bypass",
                    title = "DND Alarm Bypass",
                    subtitle = "Alarms are allowed through Do Not Disturb. Siren can pierce Silent, Vibrate, and DND.",
                    severity = CheckSeverity.OK,
                    actionLabel = null,
                )
            }
        } else {
            items += HealthCheckItem(
                id = "dnd_alarm_bypass",
                title = "DND Alarm Bypass",
                subtitle = "Alarm audio bypasses standard DND by default. Optionally check DND Settings to ensure Alarms are allowed (not Total Silence).",
                severity = CheckSeverity.OK,
                actionLabel = "DND Settings",
            )
        }

        // 3. Battery Optimization
        val ignoringBattery = isIgnoringBatteryOptimizations(context)
        items += if (ignoringBattery) {
            HealthCheckItem(
                id = "battery",
                title = "Battery Optimization",
                subtitle = "Unrestricted — CallPierce stays alive reliably in background.",
                severity = CheckSeverity.OK,
                actionLabel = null,
            )
        } else {
            HealthCheckItem(
                id = "battery",
                title = "Battery Optimization Active",
                subtitle = "Exempt CallPierce so Android / OEM battery savers do not kill call detection overnight.",
                severity = CheckSeverity.WARNING,
                actionLabel = "Disable Optimization",
            )
        }

        // 4. Phone / Call Log Access (Optional — skip cleanly on Wi-Fi tablets)
        val hasTelephony = hasTelephonyHardware(context)
        val hasPhonePerm = hasPhoneAndCallLogAccess(context)
        items += when {
            hasPhonePerm -> HealthCheckItem(
                id = "phone_access",
                title = "Cellular Call Detection",
                subtitle = "Phone & Call Log granted for direct SIM/cellular incoming caller ID.",
                severity = CheckSeverity.OK,
                actionLabel = null,
            )
            !hasTelephony -> HealthCheckItem(
                id = "phone_access",
                title = "Phone / Call Log (Skipped — Wi-Fi Device)",
                subtitle = "Optional (skip on Wi-Fi tablets). Google Meet, WhatsApp, Telegram, and Signal work without it.",
                severity = CheckSeverity.OPTIONAL,
                actionLabel = null,
            )
            else -> HealthCheckItem(
                id = "phone_access",
                title = "Phone / Call Log Access",
                subtitle = "Optional (skip on Wi-Fi tablets). Grant for direct cellular SIM number matching alongside VoIP.",
                severity = CheckSeverity.OPTIONAL,
                actionLabel = "Grant Optional",
            )
        }

        // 5. Notifications & Full-Screen Alert
        val postNotifOk = hasPostNotificationsPermission(context)
        val channel = nm.getNotificationChannel(SirenForegroundService.CHANNEL_ID)
        val channelBypassDnd = channel?.canBypassDnd() == true
        val canFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm.canUseFullScreenIntent()
        } else {
            true
        }
        items += when {
            !postNotifOk -> HealthCheckItem(
                id = "notifications",
                title = "Post Notifications Permission",
                subtitle = "Required to show the STOP SIREN control notification during an emergency call.",
                severity = CheckSeverity.CRITICAL,
                actionLabel = "Allow",
            )
            !canFullScreen -> HealthCheckItem(
                id = "notifications",
                title = "Full-Screen Lock-Screen Alert",
                subtitle = "Allow Full-Screen Intent so the giant STOP SIREN screen appears over your lock screen.",
                severity = CheckSeverity.WARNING,
                actionLabel = "Enable Full-Screen",
            )
            else -> HealthCheckItem(
                id = "notifications",
                title = "Notifications & Full-Screen Alert",
                subtitle = if (channelBypassDnd) {
                    "Granted with DND-bypassing STOP SIREN channel and lock-screen overlay."
                } else {
                    "Notifications granted. Siren channel ready."
                },
                severity = CheckSeverity.OK,
                actionLabel = null,
            )
        }

        val ready = listenerEnabled && postNotifOk
        return SystemHealthReport(
            items = items,
            dndTotalSilenceOrAlarmsBlockedWarning = dndWarning,
            oemGuidance = detectOemGuidance(),
            isReadyForCoreProtection = ready,
        )
    }

    fun detectOemGuidance(): OemGuidance? {
        val mfr = Build.MANUFACTURER.orEmpty().lowercase()
        val brand = Build.BRAND.orEmpty().lowercase()
        return when {
            mfr.contains("xiaomi") || mfr.contains("redmi") || mfr.contains("poco") ||
                brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> OemGuidance(
                manufacturerLabel = "Xiaomi / HyperOS / MIUI",
                title = "HyperOS / MIUI Reliability Checklist",
                steps = listOf(
                    "App Info → Battery → select 'No restrictions'.",
                    "App Info → Enable 'Background Autostart'.",
                    "App Info → Other permissions → allow 'Show on Lock screen' and 'Display pop-up windows while running in background'.",
                    "In Recents view, long-press CallPierce and tap the Lock icon so HyperOS never swipes it out of memory.",
                )
            )

            mfr.contains("samsung") -> OemGuidance(
                manufacturerLabel = "Samsung One UI",
                title = "Samsung One UI Reliability Checklist",
                steps = listOf(
                    "Settings → Apps → CallPierce → Battery → select 'Unrestricted'.",
                    "Settings → Battery → Background usage limits → add CallPierce to 'Never auto sleeping apps'.",
                    "Settings → Notifications → Do not disturb → Alarms and sounds → ensure 'Alarms' is ON.",
                )
            )

            mfr.contains("oneplus") || mfr.contains("oppo") || mfr.contains("realme") -> OemGuidance(
                manufacturerLabel = "OnePlus / OPPO / Realme (ColorOS / OxygenOS)",
                title = "OxygenOS / ColorOS Reliability Checklist",
                steps = listOf(
                    "App Info → Battery usage → enable 'Allow foreground activity', 'Allow background activity', and 'Allow auto launch'.",
                    "Settings → Sound & vibration → Do Not Disturb → ensure Alarms are allowed.",
                )
            )

            else -> null
        }
    }

    fun notificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun dndSettingsIntent(): Intent =
        Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun dndPolicyAccessIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun batteryOptimizationIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun fullScreenIntentSettings(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            appDetailsSettingsIntent(context)
        }

    fun exactAlarmSettingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            appDetailsSettingsIntent(context)
        }

    fun appDetailsSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun monitorChannelSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, SirenForegroundService.MONITOR_CHANNEL_ID)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun oemAutostartIntents(): List<Intent> = listOf(
        Intent().setComponent(
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        Intent().setComponent(
            ComponentName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.permission.startup.StartupAppListActivity"
            )
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        Intent().setComponent(
            ComponentName(
                "com.oplus.battery",
                "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"
            )
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
