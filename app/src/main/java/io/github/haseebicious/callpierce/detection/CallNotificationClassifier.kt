package io.github.haseebicious.callpierce.detection

/**
 * Pure-Kotlin snapshot of an Android StatusBarNotification for deterministic classification
 * and unit testing without Android framework dependencies.
 */
data class CallNotificationSnapshot(
    val key: String,
    val packageName: String,
    val category: String?,
    val template: String?,
    val callType: Int = CALL_TYPE_UNKNOWN,
    val showChronometer: Boolean = false,
    val usesChronometer: Boolean = false,
    val hasFullScreenIntent: Boolean = false,
    val actionCount: Int = 0,
    val actionTitles: List<String> = emptyList(),
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val bigText: String? = null,
    val candidateStrings: List<String> = emptyList(),
) {
    companion object {
        const val CATEGORY_CALL = "call"
        const val CALL_TYPE_UNKNOWN = -1
        const val CALL_TYPE_INCOMING = 1
        const val CALL_TYPE_ONGOING = 2
        const val CALL_TYPE_SCREENING = 3
    }
}

enum class CallClassification {
    NOT_A_CALL,
    INCOMING_RINGING,
    ONGOING_OR_ANSWERED,
    MISSED_OR_ENDED,
}

data class ClassificationDecision(
    val classification: CallClassification,
    val reason: String,
)

/**
 * Strictly separates INCOMING ringing calls from ONGOING/ANSWERED/MISSED call notifications
 * so the emergency siren never starts on an active/missed call and stops immediately when answered.
 */
object CallNotificationClassifier {

    private val MISSED_OR_ENDED_MARKERS = listOf(
        "missed",
        "ended",
        "declined",
        "canceled",
        "cancelled",
        "no answer",
        "unanswered",
        "didn't answer",
        "call back",
    )

    private val ONGOING_MARKERS = listOf(
        "ongoing",
        "in call",
        "active call",
        "return to call",
        "tap to return",
        "on hold",
        "00:",
        "connected",
        "speaking",
        "dialing",
        "calling…",
        "ringing…",
    )

    private val INCOMING_MARKERS = listOf(
        "incoming",
        "voice call",
        "video call",
        "audio call",
        "meet call",
        "whatsapp call",
        "telegram call",
        "signal call",
        "is calling",
        "calling you",
        "ringing",
    )

    private val HANGUP_ACTION_MARKERS = listOf(
        "hang up",
        "hangup",
        "end call",
        "end",
        "disconnect",
        "leave",
        "mute",
        "speaker",
    )

    private val TIMER_REGEX = Regex("""\b\d{1,2}:\d{2}\b""")

    fun classify(
        snapshot: CallNotificationSnapshot,
        isEnabledVoipPackage: Boolean,
        isDialerBackupPackage: Boolean,
    ): ClassificationDecision {
        if (!isEnabledVoipPackage && !isDialerBackupPackage) {
            return ClassificationDecision(
                CallClassification.NOT_A_CALL,
                "Package ${snapshot.packageName} is not monitored"
            )
        }

        val isCategoryCall = snapshot.category == CallNotificationSnapshot.CATEGORY_CALL
        val isCallStyle = snapshot.template?.endsWith("CallStyle") == true

        // System dialer backup packages MUST explicitly declare CATEGORY_CALL or CallStyle
        if (isDialerBackupPackage && !isCategoryCall && !isCallStyle) {
            return ClassificationDecision(
                CallClassification.NOT_A_CALL,
                "Dialer backup notification without CATEGORY_CALL or CallStyle"
            )
        }

        val isCandidateCall = isCategoryCall ||
            isCallStyle ||
            (snapshot.hasFullScreenIntent && isEnabledVoipPackage)

        if (!isCandidateCall) {
            return ClassificationDecision(
                CallClassification.NOT_A_CALL,
                "Not CATEGORY_CALL, CallStyle, or VoIP fullScreenIntent"
            )
        }

        val combinedBody = listOfNotNull(
            snapshot.text,
            snapshot.subText,
            snapshot.bigText,
        ).joinToString(" ").lowercase()

        val combinedAll = listOfNotNull(
            snapshot.title,
            snapshot.text,
            snapshot.subText,
            snapshot.bigText,
        ).joinToString(" ").lowercase()

        // 1. Chronometer active => definitively ongoing/answered call
        if (snapshot.showChronometer || snapshot.usesChronometer) {
            return ClassificationDecision(
                CallClassification.ONGOING_OR_ANSWERED,
                "Chronometer active (show=${snapshot.showChronometer}, uses=${snapshot.usesChronometer})"
            )
        }

        // 2. Explicit Android CallStyle callType extra
        if (snapshot.callType == CallNotificationSnapshot.CALL_TYPE_ONGOING) {
            return ClassificationDecision(
                CallClassification.ONGOING_OR_ANSWERED,
                "android.callType == CALL_TYPE_ONGOING (2)"
            )
        }

        // 3. Missed / ended markers in text/title
        val missedHit = MISSED_OR_ENDED_MARKERS.firstOrNull { combinedAll.contains(it) }
        if (missedHit != null) {
            return ClassificationDecision(
                CallClassification.MISSED_OR_ENDED,
                "Matched missed/ended marker '$missedHit'"
            )
        }

        // 4. Ongoing markers or live mm:ss duration timer
        val ongoingHit = ONGOING_MARKERS.firstOrNull { combinedBody.contains(it) }
        if (ongoingHit != null) {
            return ClassificationDecision(
                CallClassification.ONGOING_OR_ANSWERED,
                "Matched ongoing marker '$ongoingHit'"
            )
        }
        if (TIMER_REGEX.containsMatchIn(combinedBody)) {
            return ClassificationDecision(
                CallClassification.ONGOING_OR_ANSWERED,
                "Detected live call duration timer in notification text"
            )
        }

        // 5. Explicit incoming CallStyle type
        if (snapshot.callType == CallNotificationSnapshot.CALL_TYPE_INCOMING) {
            return ClassificationDecision(
                CallClassification.INCOMING_RINGING,
                "android.callType == CALL_TYPE_INCOMING (1) without chronometer"
            )
        }

        // If callType is present and neither 1 nor 2 (e.g., CALL_TYPE_SCREENING = 3)
        if (snapshot.callType != CallNotificationSnapshot.CALL_TYPE_UNKNOWN) {
            return ClassificationDecision(
                CallClassification.NOT_A_CALL,
                "Unhandled android.callType=${snapshot.callType}"
            )
        }

        // 6. Single hang-up action heuristic => ongoing call without chronometer
        if (snapshot.actionCount == 1) {
            val lowerActions = snapshot.actionTitles.map { it.lowercase() }
            if (lowerActions.any { title -> HANGUP_ACTION_MARKERS.any { title.contains(it) } }) {
                return ClassificationDecision(
                    CallClassification.ONGOING_OR_ANSWERED,
                    "Single hang-up/ongoing action detected: ${snapshot.actionTitles}"
                )
            }
        }

        // 7. Heuristics when android.callType is absent
        if (snapshot.actionCount >= 2) {
            return ClassificationDecision(
                CallClassification.INCOMING_RINGING,
                "Incoming heuristic: >=2 call actions (${snapshot.actionCount}) without chronometer"
            )
        }
        if (snapshot.hasFullScreenIntent) {
            return ClassificationDecision(
                CallClassification.INCOMING_RINGING,
                "Incoming heuristic: fullScreenIntent present without chronometer"
            )
        }
        val incomingHit = INCOMING_MARKERS.firstOrNull { combinedAll.contains(it) }
        if (incomingHit != null) {
            return ClassificationDecision(
                CallClassification.INCOMING_RINGING,
                "Incoming heuristic: matched marker '$incomingHit'"
            )
        }

        return ClassificationDecision(
            CallClassification.NOT_A_CALL,
            "Candidate call lacked incoming signals (actions=${snapshot.actionCount}, fsi=${snapshot.hasFullScreenIntent})"
        )
    }
}
