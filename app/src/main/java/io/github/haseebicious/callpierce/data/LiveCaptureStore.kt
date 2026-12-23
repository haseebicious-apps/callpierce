package io.github.haseebicious.callpierce.data

import io.github.haseebicious.callpierce.model.CapturedNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory capture buffer for the "Teach Me" Live Call Debugger.
 * Never persisted to disk or sent off-device.
 */
object LiveCaptureStore {

    const val CAPTURE_DURATION_MS = 2 * 60 * 1000L
    private const val MAX_ENTRIES = 60

    private val _captureUntilMillis = MutableStateFlow(0L)
    val captureUntilMillis: StateFlow<Long> = _captureUntilMillis.asStateFlow()

    private val _entries = MutableStateFlow<List<CapturedNotification>>(emptyList())
    val entries: StateFlow<List<CapturedNotification>> = _entries.asStateFlow()

    fun isCaptureActive(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val until = _captureUntilMillis.value
        if (until <= 0L) return false
        if (nowMillis > until) {
            _captureUntilMillis.value = 0L
            return false
        }
        return true
    }

    fun startCapture(nowMillis: Long = System.currentTimeMillis()) {
        _captureUntilMillis.value = nowMillis + CAPTURE_DURATION_MS
    }

    fun stopCapture() {
        _captureUntilMillis.value = 0L
    }

    fun clear() {
        _entries.value = emptyList()
    }

    fun record(entry: CapturedNotification, nowMillis: Long = System.currentTimeMillis()) {
        if (!isCaptureActive(nowMillis)) return
        val updated = (listOf(entry) + _entries.value).take(MAX_ENTRIES)
        _entries.value = updated
    }
}
