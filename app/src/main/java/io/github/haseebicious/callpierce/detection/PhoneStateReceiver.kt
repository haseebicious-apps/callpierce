package io.github.haseebicious.callpierce.detection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import io.github.haseebicious.callpierce.CallPierceApp

/**
 * Cellular incoming call detector.
 *
 * Strictly optional: if READ_PHONE_STATE / READ_CALL_LOG are denied (e.g. Wi-Fi-only tablets),
 * Android simply does not deliver the incoming number and CallPierce continues working via VoIP
 * and Dialer notification detection without errors.
 */
class PhoneStateReceiver : BroadcastReceiver() {

    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val app = context.applicationContext as? CallPierceApp ?: return

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                // Handle Android's dual-broadcast quirk:
                // 1st broadcast has null/empty EXTRA_INCOMING_NUMBER; 2nd broadcast carries the actual number.
                val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                if (!incomingNumber.isNullOrBlank()) {
                    app.coordinator.onCellularRinging(incomingNumber)
                }
            }

            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                app.coordinator.onCellularAnsweredOrEnded("OFFHOOK")
            }

            TelephonyManager.EXTRA_STATE_IDLE -> {
                app.coordinator.onCellularAnsweredOrEnded("IDLE")
            }
        }
    }
}
