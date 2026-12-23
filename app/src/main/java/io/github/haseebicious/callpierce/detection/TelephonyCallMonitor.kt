package io.github.haseebicious.callpierce.detection

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Registers an API 31+ [TelephonyCallback.CallStateListener] when READ_PHONE_STATE is granted,
 * providing an additional immediate signal when a call transitions to OFFHOOK or IDLE.
 * Safely no-ops on Wi-Fi-only devices or when permission is not granted.
 */
class TelephonyCallMonitor(
    private val context: Context,
    private val coordinator: EmergencyCallCoordinator,
) {
    private var registeredCallback: Any? = null

    fun registerIfPermitted() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (registeredCallback != null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        registerApi31(tm)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerApi31(tm: TelephonyManager) {
        val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                when (state) {
                    TelephonyManager.CALL_STATE_OFFHOOK -> {
                        coordinator.onCellularAnsweredOrEnded("OFFHOOK")
                    }
                    TelephonyManager.CALL_STATE_IDLE -> {
                        coordinator.onCellularAnsweredOrEnded("IDLE")
                    }
                }
            }
        }
        runCatching {
            tm.registerTelephonyCallback(context.mainExecutor, callback)
            registeredCallback = callback
        }
    }

    fun unregister() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val cb = registeredCallback as? TelephonyCallback ?: return
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        runCatching { tm.unregisterTelephonyCallback(cb) }
        registeredCallback = null
    }
}
