package io.github.haseebicious.callpierce.detection

/**
 * Pure-Kotlin thread-safe state tracker enforcing:
 * - Debouncing: repeated incoming notification posts for the same active call key do not restart siren.
 * - Suppression: once dismissed or answered, a call key is suppressed for [DISMISSED_TTL_MS] (60s)
 *   until removed or expired.
 */
class CallSessionTracker(
    private val dismissedTtlMs: Long = DISMISSED_TTL_MS,
    private val maxDismissedEntries: Int = MAX_DISMISSED_ENTRIES,
) {
    enum class TriggerAction {
        START_SIREN,
        DEBOUNCED_ALREADY_ACTIVE,
        SUPPRESSED_DISMISSED,
    }

    private var activeCallKey: String? = null
    private val dismissedCallKeys = LinkedHashMap<String, Long>(16, 0.75f, true)

    @Synchronized
    fun currentActiveKey(): String? = activeCallKey

    @Synchronized
    fun onIncomingMatched(callKey: String, nowMillis: Long): TriggerAction {
        pruneExpired(nowMillis)
        if (activeCallKey == callKey) {
            return TriggerAction.DEBOUNCED_ALREADY_ACTIVE
        }
        val dismissedAt = dismissedCallKeys[callKey]
        if (dismissedAt != null && (nowMillis - dismissedAt) < dismissedTtlMs) {
            return TriggerAction.SUPPRESSED_DISMISSED
        }
        activeCallKey = callKey
        return TriggerAction.START_SIREN
    }

    /**
     * Marks [callKey] as dismissed/answered and suppresses re-triggering for [dismissedTtlMs].
     * Returns true if this key was the currently active siren call.
     */
    @Synchronized
    fun onAnsweredOrDismissed(callKey: String, nowMillis: Long): Boolean {
        pruneExpired(nowMillis)
        dismissedCallKeys[callKey] = nowMillis
        trimLru()
        val wasActive = activeCallKey == callKey
        if (wasActive) {
            activeCallKey = null
        }
        return wasActive
    }

    /**
     * Dismisses whichever call is currently active (e.g., user tapped STOP SIREN or audio entered IN_CALL).
     * Returns the stopped callKey if one was active.
     */
    @Synchronized
    fun dismissActive(nowMillis: Long): String? {
        pruneExpired(nowMillis)
        val key = activeCallKey ?: return null
        activeCallKey = null
        dismissedCallKeys[key] = nowMillis
        trimLru()
        return key
    }

    /**
     * Called when a call notification is completely removed (`onNotificationRemoved`) or cellular call goes IDLE.
     * Clears active state and clears suppression for that exact key once the call ends.
     */
    @Synchronized
    fun onCallRemoved(callKey: String): Boolean {
        val wasActive = activeCallKey == callKey
        if (wasActive) {
            activeCallKey = null
        }
        dismissedCallKeys.remove(callKey)
        return wasActive
    }

    @Synchronized
    private fun pruneExpired(nowMillis: Long) {
        val iter = dismissedCallKeys.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (nowMillis - entry.value >= dismissedTtlMs) {
                iter.remove()
            }
        }
    }

    @Synchronized
    private fun trimLru() {
        while (dismissedCallKeys.size > maxDismissedEntries) {
            val eldestKey = dismissedCallKeys.entries.firstOrNull()?.key ?: break
            dismissedCallKeys.remove(eldestKey)
        }
    }

    companion object {
        const val DISMISSED_TTL_MS = 60_000L
        const val MAX_DISMISSED_ENTRIES = 64
    }
}
