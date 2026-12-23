package io.github.haseebicious.callpierce

import io.github.haseebicious.callpierce.detection.CallClassification
import io.github.haseebicious.callpierce.detection.CallNotificationClassifier
import io.github.haseebicious.callpierce.detection.CallNotificationSnapshot
import io.github.haseebicious.callpierce.detection.CallSessionTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallNotificationClassifierTest {

    @Test
    fun googleMeetIncomingVsOngoingCallStyle() {
        val incoming = CallNotificationSnapshot(
            key = "0|com.google.android.apps.tachyon|10|null|10001",
            packageName = "com.google.android.apps.tachyon",
            category = CallNotificationSnapshot.CATEGORY_CALL,
            template = "android.app.Notification\$CallStyle",
            callType = CallNotificationSnapshot.CALL_TYPE_INCOMING,
            showChronometer = false,
            usesChronometer = false,
            hasFullScreenIntent = true,
            actionCount = 2,
            actionTitles = listOf("Answer", "Decline"),
            title = "Mom",
            text = "Incoming Meet video call",
        )
        val incomingDecision = CallNotificationClassifier.classify(
            snapshot = incoming,
            isEnabledVoipPackage = true,
            isDialerBackupPackage = false,
        )
        assertEquals(CallClassification.INCOMING_RINGING, incomingDecision.classification)

        // Answered: Android switches CallStyle to CALL_TYPE_ONGOING (2) and starts chronometer
        val ongoing = incoming.copy(
            callType = CallNotificationSnapshot.CALL_TYPE_ONGOING,
            showChronometer = true,
            usesChronometer = true,
            actionCount = 1,
            actionTitles = listOf("Hang up"),
            text = "Ongoing Meet call",
        )
        val ongoingDecision = CallNotificationClassifier.classify(
            snapshot = ongoing,
            isEnabledVoipPackage = true,
            isDialerBackupPackage = false,
        )
        assertEquals(CallClassification.ONGOING_OR_ANSWERED, ongoingDecision.classification)

        // Even if callType stayed 1, usesChronometer=true MUST classify as ongoing
        val chronoOnly = incoming.copy(usesChronometer = true)
        assertEquals(
            CallClassification.ONGOING_OR_ANSWERED,
            CallNotificationClassifier.classify(chronoOnly, true, false).classification
        )
    }

    @Test
    fun whatsappIncomingVsOngoingVsMissedCall() {
        val incoming = CallNotificationSnapshot(
            key = "0|com.whatsapp|99|null|10002",
            packageName = "com.whatsapp",
            category = CallNotificationSnapshot.CATEGORY_CALL,
            template = null,
            callType = CallNotificationSnapshot.CALL_TYPE_UNKNOWN,
            showChronometer = false,
            usesChronometer = false,
            hasFullScreenIntent = true,
            actionCount = 2,
            actionTitles = listOf("Decline", "Answer"),
            title = "Dad",
            text = "Incoming voice call",
        )
        assertEquals(
            CallClassification.INCOMING_RINGING,
            CallNotificationClassifier.classify(incoming, true, false).classification
        )

        val ongoingTimer = incoming.copy(
            showChronometer = true,
            usesChronometer = true,
            actionCount = 1,
            actionTitles = listOf("Hang up"),
            text = "Ongoing voice call • 00:12",
        )
        assertEquals(
            CallClassification.ONGOING_OR_ANSWERED,
            CallNotificationClassifier.classify(ongoingTimer, true, false).classification
        )

        val singleHangupNoChrono = incoming.copy(
            hasFullScreenIntent = false,
            actionCount = 1,
            actionTitles = listOf("End call"),
            text = "WhatsApp voice call",
        )
        assertEquals(
            CallClassification.ONGOING_OR_ANSWERED,
            CallNotificationClassifier.classify(singleHangupNoChrono, true, false).classification
        )

        val missed = incoming.copy(
            hasFullScreenIntent = false,
            actionCount = 2,
            actionTitles = listOf("Call back", "Message"),
            text = "Missed voice call",
        )
        assertEquals(
            CallClassification.MISSED_OR_ENDED,
            CallNotificationClassifier.classify(missed, true, false).classification
        )
    }

    @Test
    fun dialerBackupRequiresCategoryCall() {
        val miuiNonCall = CallNotificationSnapshot(
            key = "0|com.miui.securitycenter|1|null|1000",
            packageName = "com.miui.securitycenter",
            category = "status",
            template = null,
            hasFullScreenIntent = true,
            actionCount = 2,
            title = "Security scan",
            text = "Complete",
        )
        assertEquals(
            CallClassification.NOT_A_CALL,
            CallNotificationClassifier.classify(miuiNonCall, false, true).classification
        )

        val dialerIncoming = miuiNonCall.copy(
            category = CallNotificationSnapshot.CATEGORY_CALL,
            title = "Mom",
            text = "Incoming call",
        )
        assertEquals(
            CallClassification.INCOMING_RINGING,
            CallNotificationClassifier.classify(dialerIncoming, false, true).classification
        )

        val dialerCallStyleWithoutCategory = miuiNonCall.copy(
            category = null,
            template = "android.app.Notification\$CallStyle",
            callType = CallNotificationSnapshot.CALL_TYPE_INCOMING,
            title = "Mom",
            text = "Incoming call",
        )
        assertEquals(
            CallClassification.INCOMING_RINGING,
            CallNotificationClassifier.classify(dialerCallStyleWithoutCategory, false, true).classification
        )
    }

    @Test
    fun sessionTrackerDebouncesRepeatedPostsAndSuppressesAfterDismiss() {
        val tracker = CallSessionTracker(dismissedTtlMs = 60_000L)
        val key = "0|com.whatsapp|99|null|10002"

        // 1st incoming post starts siren
        assertEquals(
            CallSessionTracker.TriggerAction.START_SIREN,
            tracker.onIncomingMatched(key, nowMillis = 1_000L)
        )

        // Repeated incoming notification updates for the same key are debounced
        assertEquals(
            CallSessionTracker.TriggerAction.DEBOUNCED_ALREADY_ACTIVE,
            tracker.onIncomingMatched(key, nowMillis = 2_000L)
        )
        assertEquals(
            CallSessionTracker.TriggerAction.DEBOUNCED_ALREADY_ACTIVE,
            tracker.onIncomingMatched(key, nowMillis = 3_500L)
        )

        // User hits STOP SIREN -> active key cleared and suppressed for 60s
        assertEquals(key, tracker.dismissActive(nowMillis = 4_000L))
        assertEquals(
            CallSessionTracker.TriggerAction.SUPPRESSED_DISMISSED,
            tracker.onIncomingMatched(key, nowMillis = 5_000L)
        )
        assertEquals(
            CallSessionTracker.TriggerAction.SUPPRESSED_DISMISSED,
            tracker.onIncomingMatched(key, nowMillis = 63_999L)
        )

        // Once notification is removed (call ended), future call with same key can trigger again
        assertFalse(tracker.onCallRemoved(key)) // already inactive, clears suppression
        assertEquals(
            CallSessionTracker.TriggerAction.START_SIREN,
            tracker.onIncomingMatched(key, nowMillis = 65_000L)
        )

        // Answered update stops active siren and suppresses re-triggering
        assertTrue(tracker.onAnsweredOrDismissed(key, nowMillis = 66_000L))
        assertEquals(
            CallSessionTracker.TriggerAction.SUPPRESSED_DISMISSED,
            tracker.onIncomingMatched(key, nowMillis = 70_000L)
        )
    }
}
