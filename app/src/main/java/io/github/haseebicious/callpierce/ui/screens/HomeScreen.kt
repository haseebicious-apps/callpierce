package io.github.haseebicious.callpierce.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haseebicious.callpierce.health.CheckSeverity
import io.github.haseebicious.callpierce.health.HealthCheckItem
import io.github.haseebicious.callpierce.health.SystemHealthChecker
import io.github.haseebicious.callpierce.ui.theme.StatusCriticalRed
import io.github.haseebicious.callpierce.ui.theme.StatusOkGreen
import io.github.haseebicious.callpierce.ui.theme.StatusWarnAmber
import io.github.haseebicious.callpierce.ui.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    viewModel: MainViewModel,
    onNavigateToContacts: () -> Unit,
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val health by viewModel.healthReport.collectAsStateWithLifecycle()
    val activeSiren by viewModel.activeSiren.collectAsStateWithLifecycle()
    val countdown by viewModel.selfTestCountdown.collectAsStateWithLifecycle()
    val auditLog by viewModel.auditLog.collectAsStateWithLifecycle()

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshSystemState() }

    val phonePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { viewModel.refreshSystemState() }

    val enabledContactCount = contacts.count { it.enabled }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Active Siren Live Banner
        activeSiren?.let { siren ->
            item(key = "active_siren") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = null,
                                modifier = Modifier.size(28.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "SIREN SOUNDING: ${siren.callerLabel}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "${siren.sourceLabel} • Alarm stream active",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { viewModel.stopActiveSiren() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.StopCircle, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("STOP SIREN NOW", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Master Protection Status Hero Card
        item(key = "hero") {
            val isProtecting = settings.masterEnabled && health.isReadyForCoreProtection
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isProtecting) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = if (isProtecting) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(32.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = when {
                                        !settings.masterEnabled -> "Protection Paused"
                                        health.isReadyForCoreProtection -> "Break-Glass Active"
                                        else -> "Setup Required"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "$enabledContactCount allowlisted contact(s) • Zero internet • 100% offline",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        Switch(
                            checked = settings.masterEnabled,
                            onCheckedChange = { viewModel.setMasterEnabled(it) },
                        )
                    }

                    if (enabledContactCount == 0) {
                        Spacer(modifier = Modifier.height(12.dp))
                        FilledTonalButton(
                            onClick = onNavigateToContacts,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Add Emergency Family Contacts")
                        }
                    }
                }
            }
        }

        // Amber Warning Banner if DND blocks Alarms or Total Silence is active
        health.dndTotalSilenceOrAlarmsBlockedWarning?.let { warningText ->
            item(key = "dnd_warning") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Do Not Disturb Blocks Alarms",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = warningText, style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                runCatching { context.startActivity(SystemHealthChecker.dndSettingsIntent()) }
                                    .onFailure {
                                        runCatching { context.startActivity(SystemHealthChecker.dndPolicyAccessIntent()) }
                                    }
                            }
                        ) {
                            Text("Open DND Settings")
                        }
                    }
                }
            }
        }

        // 5-Second Delayed Self-Test Card
        item(key = "self_test") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Self-Test Break-Glass Siren",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Tap below, enable Silent + DND, and lock your phone. Five seconds later CallPierce will blast on the Alarm stream so you can verify bypass and STOP controls.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { viewModel.startDelayedSelfTest() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = if (countdown != null) Icons.Default.StopCircle else Icons.Default.PlayArrow,
                            contentDescription = null,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (countdown != null) {
                                "Firing in ${countdown}s... (Tap to Cancel)"
                            } else {
                                "Test Emergency Siren (5s delay)"
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        // Health Checks Header
        item(key = "health_header") {
            Text(
                text = "System Health & Permissions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        items(health.items, key = { it.id }) { item ->
            HealthCheckCard(
                item = item,
                onAction = {
                    when (item.id) {
                        "background_guard" -> {
                            if (item.actionLabel == "Start Guard") {
                                viewModel.startBackgroundGuard()
                            } else {
                                runCatching {
                                    context.startActivity(SystemHealthChecker.monitorChannelSettingsIntent(context))
                                }.onFailure {
                                    runCatching {
                                        context.startActivity(SystemHealthChecker.appDetailsSettingsIntent(context))
                                    }
                                }
                            }
                        }
                        "notification_access" -> {
                            if (item.actionLabel == "Force Rebind") {
                                viewModel.forceRebindNotificationListener()
                            } else {
                                runCatching {
                                    context.startActivity(SystemHealthChecker.notificationListenerSettingsIntent())
                                }
                            }
                        }
                        "dnd_alarm_bypass" -> {
                            runCatching {
                                context.startActivity(SystemHealthChecker.dndSettingsIntent())
                            }.onFailure {
                                runCatching {
                                    context.startActivity(SystemHealthChecker.dndPolicyAccessIntent())
                                }
                            }
                        }
                        "battery" -> {
                            runCatching {
                                context.startActivity(SystemHealthChecker.batteryOptimizationIntent(context))
                            }.onFailure {
                                runCatching {
                                    context.startActivity(SystemHealthChecker.appDetailsSettingsIntent(context))
                                }
                            }
                        }
                        "phone_access" -> {
                            phonePermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_PHONE_STATE,
                                    Manifest.permission.READ_CALL_LOG,
                                )
                            )
                        }
                        "notifications" -> {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !SystemHealthChecker.hasPostNotificationsPermission(context)
                            ) {
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                runCatching {
                                    context.startActivity(SystemHealthChecker.fullScreenIntentSettings(context))
                                }
                            }
                        }
                    }
                },
                onSecondaryAction = {
                    if (item.id == "notification_access") {
                        runCatching {
                            context.startActivity(SystemHealthChecker.notificationListenerSettingsIntent())
                        }
                    }
                },
            )
        }

        // OEM / HyperOS Tailored Guidance Card
        health.oemGuidance?.let { oem ->
            item(key = "oem_guidance") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = oem.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Detected device: ${oem.manufacturerLabel}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        oem.steps.forEachIndexed { idx, step ->
                            Text(
                                text = "${idx + 1}. $step",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val launched = SystemHealthChecker.oemAutostartIntents().any { intent ->
                                        runCatching { context.startActivity(intent); true }.getOrDefault(false)
                                    }
                                    if (!launched) {
                                        runCatching {
                                            context.startActivity(SystemHealthChecker.appDetailsSettingsIntent(context))
                                        }
                                    }
                                }
                            ) {
                                Text("Open Autostart")
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(SystemHealthChecker.appDetailsSettingsIntent(context))
                                    }
                                }
                            ) {
                                Text("App Info")
                            }
                        }
                    }
                }
            }
        }

        // Recent Activity Preview
        if (auditLog.isNotEmpty()) {
            item(key = "recent_header") {
                Text(
                    text = "Recent Activity",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            items(auditLog.take(5), key = { it.id }) { ev ->
                val timeStr = SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault())
                    .format(Date(ev.timestampMillis))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = ev.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = timeStr,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = ev.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthCheckCard(
    item: HealthCheckItem,
    onAction: () -> Unit,
    onSecondaryAction: () -> Unit = {},
) {
    val (icon, tint) = when (item.severity) {
        CheckSeverity.OK -> Icons.Default.CheckCircle to StatusOkGreen
        CheckSeverity.WARNING -> Icons.Default.Warning to StatusWarnAmber
        CheckSeverity.CRITICAL -> Icons.Default.Error to StatusCriticalRed
        CheckSeverity.OPTIONAL -> Icons.Default.Info to MaterialTheme.colorScheme.secondary
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(26.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (item.actionLabel != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = onAction,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(item.actionLabel, style = MaterialTheme.typography.labelLarge)
                        }
                        if (item.secondaryActionLabel != null) {
                            OutlinedButton(
                                onClick = onSecondaryAction,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text(item.secondaryActionLabel, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}
