package io.github.haseebicious.callpierce.siren

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.haseebicious.callpierce.CallPierceApp
import io.github.haseebicious.callpierce.ui.theme.CallPierceTheme
import kotlinx.coroutines.delay

/**
 * Full-screen lock-screen dismiss overlay shown while the emergency siren is sounding.
 * Supports one-tap STOP SIREN and hardware Volume-Down press to silence immediately.
 */
class SirenAlertActivity : ComponentActivity() {

    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == SirenForegroundService.ACTION_SIREN_DISMISSED_BROADCAST) {
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureLockScreenDisplay()

        val filter = IntentFilter(SirenForegroundService.ACTION_SIREN_DISMISSED_BROADCAST)
        ContextCompat.registerReceiver(
            this,
            dismissReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val callerLabel = intent.getStringExtra(SirenForegroundService.EXTRA_CALLER_LABEL)
            ?: "Emergency Contact"
        val sourceLabel = intent.getStringExtra(SirenForegroundService.EXTRA_SOURCE_LABEL)
            ?: "Incoming Call"
        val failsafeSeconds = intent.getIntExtra(SirenForegroundService.EXTRA_FAILSAFE_SECONDS, 45)
        val isSelfTest = intent.getBooleanExtra(SirenForegroundService.EXTRA_IS_SELF_TEST, false)

        setContent {
            CallPierceTheme {
                var remainingSeconds by remember { mutableIntStateOf(failsafeSeconds) }
                LaunchedEffect(Unit) {
                    while (remainingSeconds > 0) {
                        delay(1000L)
                        remainingSeconds -= 1
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF7F1D1D),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Spacer(modifier = Modifier.height(24.dp))
                            Box(
                                modifier = Modifier
                                    .size(96.dp)
                                    .background(Color(0x33FFFFFF), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.NotificationsActive,
                                    contentDescription = "Emergency Siren",
                                    tint = Color.White,
                                    modifier = Modifier.size(54.dp),
                                )
                            }
                            Spacer(modifier = Modifier.height(24.dp))
                            Text(
                                text = if (isSelfTest) "SELF-TEST SIREN ACTIVE" else "EMERGENCY CALL",
                                color = Color(0xFFFECACA),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.6.sp,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = callerLabel,
                                color = Color.White,
                                style = MaterialTheme.typography.headlineLarge,
                                fontWeight = FontWeight.ExtraBold,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = sourceLabel,
                                color = Color(0xFFFEE2E2),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "Auto-stop failsafe in ${remainingSeconds}s • Press Volume Down to silence",
                                color = Color(0xFFFCA5A5),
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center,
                            )
                        }

                        Button(
                            onClick = { stopSirenAndClose("Stopped from lock-screen overlay") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp),
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF991B1B),
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Default.StopCircle,
                                contentDescription = null,
                                modifier = Modifier.size(30.dp),
                            )
                            Spacer(modifier = Modifier.size(12.dp))
                            Text(
                                text = "STOP SIREN",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            stopSirenAndClose("Stopped via hardware Volume Down key")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(dismissReceiver) }
        super.onDestroy()
    }

    private fun stopSirenAndClose(reason: String) {
        (applicationContext as? CallPierceApp)?.coordinator?.stopActiveSiren(reason)
        finish()
    }

    @Suppress("DEPRECATION")
    private fun configureLockScreenDisplay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    companion object {
        fun createIntent(
            context: Context,
            callerLabel: String,
            sourceLabel: String,
            failsafeSeconds: Int,
            isSelfTest: Boolean,
        ): Intent = Intent(context, SirenAlertActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(SirenForegroundService.EXTRA_CALLER_LABEL, callerLabel)
            putExtra(SirenForegroundService.EXTRA_SOURCE_LABEL, sourceLabel)
            putExtra(SirenForegroundService.EXTRA_FAILSAFE_SECONDS, failsafeSeconds)
            putExtra(SirenForegroundService.EXTRA_IS_SELF_TEST, isSelfTest)
        }
    }
}
