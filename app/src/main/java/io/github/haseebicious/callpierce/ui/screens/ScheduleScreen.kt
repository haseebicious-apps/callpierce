package io.github.haseebicious.callpierce.ui.screens

import android.app.NotificationManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haseebicious.callpierce.health.SystemHealthChecker
import io.github.haseebicious.callpierce.schedule.MorningUnmuteScheduler
import io.github.haseebicious.callpierce.shizuku.ShizukuStatus
import io.github.haseebicious.callpierce.ui.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScheduleScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val schedule by viewModel.schedule.collectAsStateWithLifecycle()
    val shizukuStatus by viewModel.shizukuStatus.collectAsStateWithLifecycle()

    var showTimePicker by remember { mutableStateOf(false) }

    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val hasDndPolicyAccess = nm.isNotificationPolicyAccessGranted
    val canExactAlarm = MorningUnmuteScheduler.canScheduleExactAlarms(context)
    val nextTriggerMillis = remember(schedule) {
        MorningUnmuteScheduler.computeNextTriggerMillis(schedule)
    }

    val days = listOf(
        Calendar.SUNDAY to "Sun",
        Calendar.MONDAY to "Mon",
        Calendar.TUESDAY to "Tue",
        Calendar.WEDNESDAY to "Wed",
        Calendar.THURSDAY to "Thu",
        Calendar.FRIDAY to "Fri",
        Calendar.SATURDAY to "Sat",
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Alarm, contentDescription = null)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Scheduled Morning Un-Mute",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "Optional power-user module (OFF by default)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(
                            checked = schedule.enabled,
                            onCheckedChange = { enabled ->
                                viewModel.updateSchedule { it.copy(enabled = enabled) }
                            },
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Automatically restores your Ringer and Notification volumes every morning using Doze-immune AlarmClock scheduling. Emergency CallPierce siren bypass works independently whether this is ON or OFF.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (schedule.enabled && (!hasDndPolicyAccess || !canExactAlarm)) {
            item(key = "schedule_perms") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Optional Schedule Permissions Needed",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        if (!hasDndPolicyAccess) {
                            Text(
                                text = "• Grant Do Not Disturb Access so CallPierce can switch ringer mode from Silent back to Normal.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(SystemHealthChecker.dndPolicyAccessIntent())
                                    }
                                }
                            ) {
                                Text("Grant DND Policy Access")
                            }
                        }
                        if (!canExactAlarm) {
                            Text(
                                text = "• Allow Alarms & Reminders so morning un-mute fires on time even in Deep Doze.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(SystemHealthChecker.exactAlarmSettingsIntent(context))
                                    }
                                }
                            ) {
                                Text("Allow Exact Alarms")
                            }
                        }
                    }
                }
            }
        }

        item(key = "time_and_days") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("Wake Un-Mute Time", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = String.format(Locale.getDefault(), "%02d:%02d", schedule.hour, schedule.minute),
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            if (schedule.enabled && nextTriggerMillis != null) {
                                val nextStr = SimpleDateFormat("EEE, MMM d 'at' HH:mm", Locale.getDefault())
                                    .format(Date(nextTriggerMillis))
                                Text(
                                    text = "Next scheduled: $nextStr",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        FilledTonalButton(onClick = { showTimePicker = true }) {
                            Text("Change Time")
                        }
                    }

                    Text("Active Days", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        days.forEach { (dayConst, label) ->
                            val selected = dayConst in schedule.daysOfWeek
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    viewModel.updateSchedule { current ->
                                        val next = current.daysOfWeek.toMutableSet()
                                        if (selected && next.size > 1) {
                                            next.remove(dayConst)
                                        } else {
                                            next.add(dayConst)
                                        }
                                        current.copy(daysOfWeek = next)
                                    }
                                },
                                label = { Text(label) },
                            )
                        }
                    }

                    Text(
                        text = "Target Ringer Volume: ${schedule.ringerVolumePercent}%",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Slider(
                        value = schedule.ringerVolumePercent.toFloat(),
                        onValueChange = { v ->
                            viewModel.updateSchedule { it.copy(ringerVolumePercent = v.roundToInt()) }
                        },
                        valueRange = 10f..100f,
                        steps = 8,
                    )

                    Text(
                        text = "Target Notification Volume: ${schedule.notificationVolumePercent}%",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Slider(
                        value = schedule.notificationVolumePercent.toFloat(),
                        onValueChange = { v ->
                            viewModel.updateSchedule { it.copy(notificationVolumePercent = v.roundToInt()) }
                        },
                        valueRange = 10f..100f,
                        steps = 8,
                    )
                }
            }
        }

        // Optional Power-User Shizuku Card
        item(key = "shizuku_card") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Terminal, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Also clear manual DND via Shizuku",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Switch(
                            checked = schedule.clearManualDndViaShizuku,
                            onCheckedChange = { enabled ->
                                viewModel.updateSchedule { it.copy(clearManualDndViaShizuku = enabled) }
                            },
                        )
                    }

                    Text(
                        text = "Android 15+ blocks standard apps from turning off manually enabled Do Not Disturb. If you run Shizuku, this optional toggle invokes `cmd notification set_dnd off` via a Shizuku UserService at your scheduled wake time. Completely optional — if Shizuku is absent or stopped, CallPierce gracefully skips this step and still restores ringer volumes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    val statusText = when (shizukuStatus) {
                        ShizukuStatus.READY -> "Shizuku Status: Connected & Authorized"
                        ShizukuStatus.PERMISSION_REQUIRED -> "Shizuku Status: Running — Permission Required"
                        ShizukuStatus.NOT_RUNNING_OR_NOT_INSTALLED -> "Shizuku Status: Not Installed or Not Running (Safe to Ignore)"
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )

                    if (schedule.clearManualDndViaShizuku) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (shizukuStatus == ShizukuStatus.PERMISSION_REQUIRED) {
                                FilledTonalButton(onClick = { viewModel.requestShizukuPermission() }) {
                                    Text("Authorize Shizuku")
                                }
                            }
                            if (shizukuStatus == ShizukuStatus.READY) {
                                OutlinedButton(onClick = { viewModel.testClearDndViaShizuku() }) {
                                    Text("Test Clear DND Now")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTimePicker) {
        val state = rememberTimePickerState(
            initialHour = schedule.hour,
            initialMinute = schedule.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("Select Morning Un-Mute Time") },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.updateSchedule {
                            it.copy(hour = state.hour, minute = state.minute)
                        }
                        showTimePicker = false
                    }
                ) {
                    Text("Set Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}
