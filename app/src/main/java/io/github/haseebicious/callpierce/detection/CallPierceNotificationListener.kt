package io.github.haseebicious.callpierce.detection

import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.haseebicious.callpierce.CallPierceApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

class CallPierceNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isListenerConnected.value = true
        (applicationContext as? CallPierceApp)?.coordinator?.syncMonitorService()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isListenerConnected.value = false
        (applicationContext as? CallPierceApp)?.coordinator?.syncMonitorService()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Safety net: if notifications are arriving, the listener is definitely bound
        if (!_isListenerConnected.value) {
            _isListenerConnected.value = true
        }
        if (sbn == null) return
        if (sbn.packageName == packageName) return

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: Bundle.EMPTY

        val (candidates, callPersonSummary) = extractCallerCandidates(extras)
        val showChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        // Check legacy/OEM chronometer flags alongside EXTRA_SHOW_CHRONOMETER
        val usesChronometer = showChronometer ||
            extras.getBoolean("android.usesChronometer", false) ||
            (extras.getLong("android.chronometerBase", 0L) > 0L)

        val actionTitles = notification.actions
            ?.mapNotNull { it.title?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            ?: emptyList()

        val snapshot = CallNotificationSnapshot(
            key = sbn.key,
            packageName = sbn.packageName,
            category = notification.category,
            template = extras.getString(Notification.EXTRA_TEMPLATE),
            callType = extras.getInt("android.callType", CallNotificationSnapshot.CALL_TYPE_UNKNOWN),
            showChronometer = showChronometer,
            usesChronometer = usesChronometer,
            hasFullScreenIntent = notification.fullScreenIntent != null,
            actionCount = notification.actions?.size ?: 0,
            actionTitles = actionTitles,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            candidateStrings = candidates,
        )

        val app = applicationContext as? CallPierceApp ?: return
        app.coordinator.onNotificationPosted(snapshot, callPersonSummary)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val app = applicationContext as? CallPierceApp ?: return
        app.coordinator.onNotificationRemoved(sbn.key)
    }

    @Suppress("DEPRECATION")
    private fun extractCallerCandidates(extras: Bundle): Pair<List<String>, String?> {
        val candidates = linkedSetOf<String>()
        var callPersonSummary: String? = null

        // 1. Notification.EXTRA_CALL_PERSON (API 31+, CallStyle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callPerson = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java)
            } else {
                extras.getParcelable(Notification.EXTRA_CALL_PERSON) as? Person
            }
            if (callPerson != null) {
                val pName = callPerson.name?.toString()?.trim().orEmpty()
                val pUri = callPerson.uri?.trim().orEmpty()
                if (pName.isNotEmpty()) candidates.add(pName)
                if (pUri.isNotEmpty()) candidates.add(pUri)
                callPersonSummary = listOf(pName, pUri).filter { it.isNotEmpty() }.joinToString(" | ")
                    .ifEmpty { null }
            }
        }

        // 2. Notification.EXTRA_MESSAGING_PERSON & EXTRA_PEOPLE_LIST (API 28+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val messagingPerson = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
            } else {
                extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON) as? Person
            }
            if (messagingPerson != null) {
                messagingPerson.name?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let(candidates::add)
                messagingPerson.uri?.trim()?.takeIf(String::isNotEmpty)?.let(candidates::add)
            }

            val peopleList: ArrayList<Person>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST, Person::class.java)
            } else {
                extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST)
            }
            peopleList?.forEach { person ->
                person.name?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let(candidates::add)
                person.uri?.trim()?.takeIf(String::isNotEmpty)?.let(candidates::add)
            }
        }

        // 3. Standard text fields
        listOf(
            Notification.EXTRA_TITLE,
            Notification.EXTRA_CONVERSATION_TITLE,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_SUB_TEXT,
        ).forEach { key ->
            extras.getCharSequence(key)?.toString()?.trim()?.takeIf(String::isNotEmpty)?.let {
                candidates.add(it)
            }
        }

        return candidates.toList() to callPersonSummary
    }

    companion object {
        private val _isListenerConnected = MutableStateFlow(false)
        val isListenerConnected: StateFlow<Boolean> = _isListenerConnected.asStateFlow()

        private val lastToggleMillis = AtomicLong(0L)

        fun requestRebindIfNeeded(context: Context, forceComponentToggle: Boolean = false) {
            if (_isListenerConnected.value) return
            val component = ComponentName(
                context.applicationContext,
                CallPierceNotificationListener::class.java
            )
            // First try official API 24+ requestRebind()
            runCatching { requestRebind(component) }

            // On HyperOS/MIUI/ColorOS/Samsung, Android often ignores requestRebind() if the service
            // was never bound yet. Toggling the component state forces NotificationManagerService to
            // immediately re-evaluate and bind the listener (rate-limited to avoid loops).
            val now = System.currentTimeMillis()
            val last = lastToggleMillis.get()
            if (forceComponentToggle || (now - last > 15_000L)) {
                if (lastToggleMillis.compareAndSet(last, now)) {
                    runCatching {
                        val pm = context.applicationContext.packageManager
                        pm.setComponentEnabledSetting(
                            component,
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP,
                        )
                        pm.setComponentEnabledSetting(
                            component,
                            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                            PackageManager.DONT_KILL_APP,
                        )
                        requestRebind(component)
                    }
                }
            }
        }
    }
}
