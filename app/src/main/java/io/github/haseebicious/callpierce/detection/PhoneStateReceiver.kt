package io.github.haseebicious.callpierce.detection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import io.github.haseebicious.callpierce.CallPierceApp

/**
 * Cellular incoming call detector.
 *
 * Uses [goAsync] so Android preserves the BroadcastReceiver's background-start window while
 * evaluating the allowlist and launching [io.github.haseebicious.callpierce.siren.SirenForegroundService].
 */
class PhoneStateReceiver : BroadcastReceiver() {

    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val app = context.applicationContext as? CallPierceApp ?: return

        val pendingResult = goAsync()
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                // Handle Android's dual-broadcast quirk:
                // 1st broadcast has null/empty EXTRA_INCOMING_NUMBER; 2nd carries the actual number.
                val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                if (!incomingNumber.isNullOrBlank()) {
                    app.coordinator.onCellularRinging(incomingNumber) {
                        pendingResult.finish()
                    }
                } else {
                    pendingResult.finish()
                }
            }

            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                app.coordinator.onCellularAnsweredOrEnded("OFFHOOK") {
                    pendingResult.finish()
                }
            }

            TelephonyManager.EXTRA_STATE_IDLE -> {
                app.coordinator.onCellularAnsweredOrEnded("IDLE") {
                    pendingResult.finish()
                }
            }

            else -> pendingResult.finish()
        }
    }
}
