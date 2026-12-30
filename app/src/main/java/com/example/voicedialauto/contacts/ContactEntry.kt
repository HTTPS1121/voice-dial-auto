package com.example.voicedialauto.contacts

/**
 * One dial target: a visible person ([Person]) with one chosen phone number.
 * Produced only by [ContactVisibility]; matching and lists consume these.
 */
data class ContactEntry(
    /** Representative aggregated contactId of the person. */
    val contactId: Long,
    val displayName: String,
    val number: String,
    val numberLabel: String = "",
    /**
     * Extra matchable names: given/family from StructuredName, phonetic name, nickname.
     * Not shown in the UI; used only by [ContactMatcher].
     */
    val aliases: List<String> = emptyList(),
    /** Identity of the person behind this entry (see [Person.id]). */
    val personId: String = contactId.toString(),
    /** Whether [number] is a mobile (see [MobileNumbers]). */
    val isMobile: Boolean = false,
) {
    /** Unique per dial target (a person may contribute several numbers). */
    val key: String get() = "$personId|${NumberSelector.digits(number)}"
}

data class ScoredContact(val contact: ContactEntry, val score: Double)
