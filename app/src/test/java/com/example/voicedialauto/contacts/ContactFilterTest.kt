package com.example.voicedialauto.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactFilterTest {

    private val googleKey = ContactFilter.accountKey("me@gmail.com", "com.google")
    private val localKey = ContactFilter.accountKey(null, null)
    private val familyKey = ContactFilter.labelKey(googleKey, 10)
    private val workKey = ContactFilter.labelKey(googleKey, 11)
    private val googleUngrouped = ContactFilter.ungroupedKey(googleKey)
    private val localUngrouped = ContactFilter.ungroupedKey(localKey)

    private val google = AccountSource(
        key = googleKey,
        title = "me@gmail.com",
        typeLabel = "Google",
        isLocal = false,
        contactCount = 5,
        labels = listOf(
            LabelSource(familyKey, "משפחה", 2),
            LabelSource(workKey, "עבודה", 2),
            LabelSource(googleUngrouped, "ללא תגית", 1, isUngrouped = true),
        ),
    )
    private val local = AccountSource(
        key = localKey,
        title = "מקומי (במכשיר)",
        typeLabel = "מקומי במכשיר",
        isLocal = true,
        contactCount = 3,
        labels = listOf(LabelSource(localUngrouped, "ללא תגית", 3, isUngrouped = true)),
    )

    private fun entry(name: String, vararg leaves: String) =
        ContactEntry(1, name, "0501234567", "", emptyList(), leaves.toSet())

    @Test
    fun defaultShowsEverything() {
        val entries = listOf(entry("דנה", familyKey), entry("יוסי", localUngrouped))
        assertEquals(entries, ContactFilter.filter(entries, emptySet(), emptyList()))
        assertEquals(AccountSelection.ALL, ContactFilter.accountSelection(google, emptySet()))
    }

    @Test
    fun deselectedLabelHidesOnlyItsContacts() {
        val entries = listOf(entry("דנה", familyKey), entry("יוסי", workKey))
        val shown = ContactFilter.filter(entries, setOf(familyKey), emptyList())
        assertEquals(listOf("יוסי"), shown.map { it.displayName })
        assertEquals(
            AccountSelection.PARTIAL,
            ContactFilter.accountSelection(google, setOf(familyKey)),
        )
    }

    @Test
    fun deselectedLabelHidesContactEvenIfAlsoElsewhere() {
        // Bug report 0.28: deselecting a label still showed its contacts in recognition
        // because a copy in another account/label kept them visible. Explicit deselect hides.
        val entries = listOf(entry("דנה", familyKey, localUngrouped))
        assertEquals(0, ContactFilter.filter(entries, setOf(familyKey), emptyList()).size)
        assertEquals(0, ContactFilter.filter(entries, setOf(localUngrouped), emptyList()).size)
        assertEquals(1, ContactFilter.filter(entries, setOf(workKey), emptyList()).size)
    }

    @Test
    fun shownCountCountsDistinctContactsNotNumbers() {
        // Bug report 0.28: "מוצגים X מתוך Y" counted dial entries (numbers), so a contact
        // with two numbers counted twice and the numbers never matched the label counts.
        val entries = listOf(
            ContactEntry(1, "דנה", "0501111111", "", emptyList(), setOf(familyKey)),
            ContactEntry(1, "דנה", "0502222222", "", emptyList(), setOf(familyKey)),
            ContactEntry(2, "יוסי", "0503333333", "", emptyList(), setOf(workKey)),
        )
        assertEquals(2, ContactFilter.distinctContactCount(entries))
        assertEquals(
            1,
            ContactFilter.distinctContactCount(
                ContactFilter.filter(entries, setOf(familyKey), emptyList()),
            ),
        )
    }

    @Test
    fun toggleAccountSelectsAndDeselectsAllLeaves() {
        val off = ContactFilter.toggleAccount(google, emptySet())
        assertEquals(google.labels.map { it.key }.toSet(), off)
        assertEquals(AccountSelection.NONE, ContactFilter.accountSelection(google, off))
        val partial = setOf(familyKey)
        assertEquals(emptySet<String>(), ContactFilter.toggleAccount(google, partial))
        assertEquals(emptySet<String>(), ContactFilter.toggleAccount(google, off))
    }

    @Test
    fun selectAllAndDeselectAll() {
        val accounts = listOf(google, local)
        val none = ContactFilter.deselectAll(accounts)
        assertEquals(4, none.size)
        val entries = listOf(entry("דנה", familyKey), entry("יוסי", localUngrouped))
        assertTrue(ContactFilter.filter(entries, none, emptyList()).isEmpty())
        assertEquals(emptySet<String>(), ContactFilter.selectAll())
    }

    @Test
    fun excludedNameWinsOverSelection() {
        val entries = listOf(entry("דנה כהן", familyKey), entry("יוסי לוי", familyKey))
        val shown = ContactFilter.filter(entries, emptySet(), listOf("דנה כהן"))
        assertEquals(listOf("יוסי לוי"), shown.map { it.displayName })
    }

    @Test
    fun exclusionMatchingIsNormalized() {
        assertTrue(ContactFilter.isExcluded("דָּנָה כהן", emptyList(), setOf(ContactFilter.normalizeName("דנה כהן"))))
        assertTrue(ContactFilter.isExcluded("Dana Cohen", emptyList(), setOf(ContactFilter.normalizeName("dana cohen"))))
        assertFalse(ContactFilter.isExcluded("דנה לוי", emptyList(), setOf(ContactFilter.normalizeName("דנה כהן"))))
    }

    @Test
    fun addExclusionRejectsBlankAndDuplicates() {
        assertNull(ContactFilter.addExclusion(emptyList(), "   "))
        val one = ContactFilter.addExclusion(emptyList(), "  דנה   כהן ")
        assertEquals(listOf("דנה כהן"), one)
        assertNull(ContactFilter.addExclusion(one!!, "דנה כהן"))
        assertNull(ContactFilter.addExclusion(one, "דָּנָה כהן"))
        assertEquals(2, ContactFilter.addExclusion(one, "יוסי לוי")!!.size)
    }

    @Test
    fun unknownSourcesFailOpen() {
        val entries = listOf(entry("דנה"))
        val shown = ContactFilter.filter(entries, setOf(familyKey, localUngrouped), emptyList())
        assertEquals(1, shown.size)
        assertTrue(ContactFilter.filter(entries, emptySet(), listOf("דנה")).isEmpty())
    }

    @Test
    fun localAccountDetectionAndTitles() {
        assertTrue(ContactFilter.isLocalAccount(null, null))
        assertTrue(ContactFilter.isLocalAccount("", ""))
        assertFalse(ContactFilter.isLocalAccount("me@gmail.com", "com.google"))
        assertEquals("מקומי (במכשיר)", ContactFilter.accountTitle(null, null))
        assertEquals("Google", ContactFilter.typeLabel("me@gmail.com", "com.google"))
        assertEquals("WhatsApp", ContactFilter.typeLabel("050", "com.whatsapp"))
        assertEquals("com.example.sync", ContactFilter.typeLabel("x", "com.example.sync"))
    }
}
