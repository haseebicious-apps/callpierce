package io.github.haseebicious.callpierce.matcher

import io.github.haseebicious.callpierce.model.CallSource
import io.github.haseebicious.callpierce.model.EmergencyContact

data class MatchResult(
    val contact: EmergencyContact,
    val matchedBy: String,
    val matchedValue: String,
)

object AllowlistMatcher {

    /**
     * Evaluates all extracted caller [candidateStrings] against enabled [contacts] that
     * allow [source]. Phone number matches take priority over name/alias matches.
     */
    fun findMatch(
        candidateStrings: List<String>,
        source: CallSource,
        contacts: List<EmergencyContact>,
    ): MatchResult? {
        val nonBlankCandidates = candidateStrings.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        if (nonBlankCandidates.isEmpty()) return null

        val eligibleContacts = contacts.filter { contact ->
            contact.enabled && source in contact.enabledSources
        }

        // Pass 1: Phone number matching (strongest signal)
        for (contact in eligibleContacts) {
            if (contact.phoneNumbers.isEmpty()) continue
            for (candidate in nonBlankCandidates) {
                val matchedPhone = PhoneMatcher.matchesAnyInText(candidate, contact.phoneNumbers)
                if (matchedPhone != null) {
                    return MatchResult(
                        contact = contact,
                        matchedBy = "Phone",
                        matchedValue = matchedPhone,
                    )
                }
            }
        }

        // Pass 2: Display name and alias matching
        for (contact in eligibleContacts) {
            val allNames = buildList {
                if (contact.displayName.isNotBlank()) add(contact.displayName)
                addAll(contact.aliases)
            }
            for (candidate in nonBlankCandidates) {
                for (alias in allNames) {
                    if (AliasMatcher.matches(candidate, alias)) {
                        return MatchResult(
                            contact = contact,
                            matchedBy = if (alias == contact.displayName) "Name" else "Alias",
                            matchedValue = alias,
                        )
                    }
                }
            }
        }

        return null
    }
}
