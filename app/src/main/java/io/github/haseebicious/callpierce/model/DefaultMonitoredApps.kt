package io.github.haseebicious.callpierce.model

object DefaultMonitoredApps {

    fun defaults(): List<MonitoredApp> = listOf(
        // Google Meet
        MonitoredApp(
            packageName = "com.google.android.apps.tachyon",
            displayName = "Google Meet (Calling)",
            source = CallSource.GOOGLE_MEET,
            enabled = true,
        ),
        MonitoredApp(
            packageName = "com.google.android.apps.meetings",
            displayName = "Google Meet",
            source = CallSource.GOOGLE_MEET,
            enabled = true,
        ),
        // WhatsApp
        MonitoredApp(
            packageName = "com.whatsapp",
            displayName = "WhatsApp",
            source = CallSource.WHATSAPP,
            enabled = true,
        ),
        MonitoredApp(
            packageName = "com.whatsapp.w4b",
            displayName = "WhatsApp Business",
            source = CallSource.WHATSAPP,
            enabled = true,
        ),
        // Telegram
        MonitoredApp(
            packageName = "org.telegram.messenger",
            displayName = "Telegram",
            source = CallSource.TELEGRAM,
            enabled = true,
        ),
        MonitoredApp(
            packageName = "org.telegram.messenger.web",
            displayName = "Telegram (Direct APK)",
            source = CallSource.TELEGRAM,
            enabled = true,
        ),
        MonitoredApp(
            packageName = "org.thunderdog.challegram",
            displayName = "Telegram X",
            source = CallSource.TELEGRAM,
            enabled = true,
        ),
        // Signal
        MonitoredApp(
            packageName = "org.thoughtcrime.securesms",
            displayName = "Signal",
            source = CallSource.SIGNAL,
            enabled = true,
        ),
        // System Dialers (backup for cellular if READ_CALL_LOG is denied or OEM strips EXTRA_INCOMING_NUMBER)
        MonitoredApp(
            packageName = "com.google.android.dialer",
            displayName = "Google Phone (Dialer)",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.android.incallui",
            displayName = "System InCall UI",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.android.phone",
            displayName = "Android Phone Service",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.android.server.telecom",
            displayName = "Android Telecom",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.android.server.telecomui",
            displayName = "Telecom Call UI",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.android.contacts",
            displayName = "System Contacts / Dialer",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.samsung.android.incallui",
            displayName = "Samsung Call UI",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.samsung.android.dialer",
            displayName = "Samsung Phone (Dialer)",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.xiaomi.phone",
            displayName = "Xiaomi / HyperOS Phone",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.miui.securitycenter",
            displayName = "Xiaomi / HyperOS Call Guard",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.oplus.dialer",
            displayName = "OnePlus / OPPO Dialer",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.oneplus.dialer",
            displayName = "OnePlus Phone",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
        MonitoredApp(
            packageName = "com.coloros.incallui",
            displayName = "ColorOS / OxygenOS Call UI",
            source = CallSource.CELLULAR,
            enabled = true,
            isDialerBackup = true,
        ),
    )

    val DEFAULT_DIALER_PACKAGES: Set<String> = defaults()
        .filter { it.isDialerBackup }
        .map { it.packageName }
        .toSet()

    val DEFAULT_VOIP_PACKAGES: Set<String> = defaults()
        .filterNot { it.isDialerBackup }
        .map { it.packageName }
        .toSet()
}
