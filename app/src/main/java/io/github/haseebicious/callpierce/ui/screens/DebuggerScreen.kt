package io.github.haseebicious.callpierce.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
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
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haseebicious.callpierce.BuildConfig
import io.github.haseebicious.callpierce.model.CapturedNotification
import io.github.haseebicious.callpierce.ui.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DebuggerScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val entries by viewModel.capturedNotifications.collectAsStateWithLifecycle()
    val captureUntil by viewModel.captureUntilMillis.collectAsStateWithLifecycle()

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val remainingMs = (captureUntil - nowMillis).coerceAtLeast(0L)
    val isCapturing = remainingMs > 0L

    LaunchedEffect(captureUntil) {
        while (captureUntil > System.currentTimeMillis()) {
            nowMillis = System.currentTimeMillis()
            delay(500L)
        }
        nowMillis = System.currentTimeMillis()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "intro") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BugReport, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Live Call Debugger (\"Teach Me\")",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Start a 2-minute in-memory capture and place a test call from Google Meet, WhatsApp, Telegram, or Signal. CallPierce displays the exact notification metadata and lets you whitelist that caller in one tap.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { viewModel.toggleLiveCapture() },
                        colors = if (isCapturing) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = if (isCapturing) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        val remSec = (remainingMs / 1000L).toInt()
                        val mins = remSec / 60
                        val secs = remSec % 60
                        Text(
                            text = if (isCapturing) {
                                String.format(Locale.US, "Stop Capture (%d:%02d left)", mins, secs)
                            } else {
                                "Start 2-Minute Capture"
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val report = buildAnonymizedReport(entries)
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("CallPierce Diagnostic Report", report))
                                viewModel.postBanner("Copied anonymized diagnostic report")
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Report")
                        }
                        OutlinedButton(
                            onClick = { viewModel.clearCapturedEntries() },
                            enabled = entries.isNotEmpty(),
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear")
                        }
                    }
                }
            }
        }

        if (entries.isEmpty()) {
            item(key = "empty") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = if (isCapturing) "Listening for incoming call notifications..." else "No captured events yet",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Captured events stay in RAM only and are cleared when you close the app or tap Clear.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(entries, key = { it.id }) { entry ->
                CapturedNotificationCard(
                    entry = entry,
                    onWhitelist = { viewModel.whitelistCapturedCaller(entry) },
                )
            }
        }
    }
}

@Composable
private fun CapturedNotificationCard(
    entry: CapturedNotification,
    onWhitelist: () -> Unit,
) {
    val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMillis))
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (entry.matched) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            }
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = entry.packageName,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = timeStr,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(onClick = {}, label = { Text(entry.classification) })
                AssistChip(
                    onClick = {},
                    label = { Text(if (entry.matched) "MATCHED" else "NOT MATCHED") },
                )
            }

            if (!entry.title.isNullOrBlank()) {
                Text("Title: ${entry.title}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
            if (!entry.text.isNullOrBlank()) {
                Text("Text: ${entry.text}", style = MaterialTheme.typography.bodySmall)
            }
            if (!entry.callPerson.isNullOrBlank()) {
                Text("CallPerson: ${entry.callPerson}", style = MaterialTheme.typography.bodySmall)
            }

            Text(
                text = "cat=${entry.category} | tpl=${entry.template?.substringAfterLast('.') ?: "null"} | callType=${entry.callType} | chrono=${entry.showChronometer}/${entry.usesChronometer} | fsi=${entry.hasFullScreenIntent} | actions=${entry.actionCount}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "Result: ${entry.matchReason}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )

            if (entry.candidateStrings.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                FilledTonalButton(
                    onClick = onWhitelist,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Whitelist This Caller")
                }
            }
        }
    }
}

private fun buildAnonymizedReport(entries: List<CapturedNotification>): String {
    val sb = StringBuilder()
    sb.appendLine("=== CallPierce Anonymized Diagnostic Report ===")
    sb.appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
    sb.appendLine("Captured Entries: ${entries.size}")
    sb.appendLine()
    entries.forEachIndexed { idx, e ->
        sb.appendLine("[$idx] pkg=${e.packageName} class=${e.classification} matched=${e.matched}")
        sb.appendLine("    cat=${e.category} tpl=${e.template} callType=${e.callType} chrono=${e.showChronometer}/${e.usesChronometer} fsi=${e.hasFullScreenIntent} actions=${e.actionCount}")
        sb.appendLine("    titleLen=${e.title?.length ?: 0} textLen=${e.text?.length ?: 0} hasCallPerson=${!e.callPerson.isNullOrBlank()} candidates=${e.candidateStrings.size}")
    }
    return sb.toString()
}
