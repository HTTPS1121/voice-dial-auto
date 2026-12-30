package com.example.voicedialauto.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Visibility rules (SPEC §6a): one function for recognition, lists and counts.
 * Deselecting a source hides its people with no bypass through another real copy;
 * shadow accounts are not sources at all; has-phone-only hides only people with no
 * number at all — a landline-only person stays shown and dialable.
 */
class ContactFilterTest {

    private var rawSeq = 0L
    private fun copy(contactId: Long, name: String?, type: String?, groups: Set<Long> = emptySet()) =
        RawCopy(++rawSeq, contactId, name, type, groups)

    private fun phone(
        contactId: Long, rawId: Long?, name: String, number: String,
        type: Int? = MobileNumbers.TYPE_MOBILE, superPrimary: Boolean = false,
    ) = RawPhone(contactId, rawId, name, number, type, "", null, superPrimary)

    private val googleKey = ContactFilter.accountKey("me@gmail.com", "com.google")
    private val familyKey = ContactFilter.labelKey(googleKey, 10)
    private val workKey = ContactFilter.labelKey(googleKey, 11)
    private val localKey = ContactFilter.accountKey(null, null)
    private val localUngrouped = ContactFilter.ungroupedKey(localKey)

    /**
     * דנה: Google/משפחה, mobile+home. יוסי: Google/עבודה + local copy, mobile.
     * משה: Google/עבודה, landline only. חני: WhatsApp only (shadow), mobile.
     * רות: Google/משפחה, no number at all.
     */
    private fun catalog(): ContactCatalog {
        val g1 = copy(1, "me@gmail.com", "com.google", setOf(10))
        val g2 = copy(2, "me@gmail.com", "com.google", setOf(11))
        val l2 = copy(3, null, null)
        val g4 = copy(4, "me@gmail.com", "com.google", setOf(11))
        val wa5 = copy(5, "0544444444", "com.whatsapp")
        val g6 = copy(6, "me@gmail.com", "com.google", setOf(10))
        val wa7 = copy(7, "0507777777", "com.whatsapp")
        return ContactCatalogBuilder.build(
            phones = listOf(
                phone(1, g1.rawId, "דנה כהן", "050-1111111"),
                phone(1, g1.rawId, "דנה כהן", "03-1111111", type = 1),
                phone(2, g2.rawId, "יוסי לוי", "052-2222222"),
                phone(3, l2.rawId, "יוסי לוי", "052-2222222"),
                phone(4, g4.rawId, "משה כהן", "03-3333333", type = 1),
                phone(5, wa5.rawId, "חני כהן", "054-4444444"),
            ),
            copies = listOf(g1, g2, l2, g4, wa5, g6, wa7),
            groupTitles = mapOf(10L to "משפחה", 11L to "עבודה"),
            aliasesByContactId = emptyMap(),
            // רות: real copy, no number at all. Contact 7: phoneless shadow-only, ignored.
            phoneless = listOf(PhonelessContact(6, "רות כהן"), PhonelessContact(7, "צל בלי מספר")),
        )
    }

    private fun shownNames(catalog: ContactCatalog, settings: FilterSettings): Set<String> =
        ContactVisibility.snapshot(catalog, settings).entries.map { it.displayName }.toSet()

    @Test
    fun defaultShowsEveryone() {
        val snap = ContactVisibility.snapshot(catalog(), FilterSettings())
        assertEquals(5, snap.shownCount)
        assertEquals(5, snap.totalCount)
        assertEquals(setOf("דנה כהן", "יוסי לוי", "משה כהן", "חני כהן"), shownNames(catalog(), FilterSettings()))
        // Shadow account never appears in Settings.
        assertEquals(setOf("me@gmail.com", "מקומי (במכשיר)"), snap.accounts.map { it.title }.toSet())
    }

    @Test
    fun deselectedLabelHidesItsPeople() {
        val settings = FilterSettings(deselectedLeaves = setOf(familyKey))
        assertEquals(setOf("יוסי לוי", "משה כהן", "חני כהן"), shownNames(catalog(), settings))
    }

    @Test
    fun deselectedLabelHidesEvenIfAlsoElsewhere() {
        // יוסי is in Google/עבודה and in local. Deselecting either hides him:
        // no bypass through the other real copy (0.28 bug report, kept in the rebuild).
        assertFalse("יוסי לוי" in shownNames(catalog(), FilterSettings(setOf(workKey))))
        assertFalse("יוסי לוי" in shownNames(catalog(), FilterSettings(setOf(localUngrouped))))
        assertTrue("יוסי לוי" in shownNames(catalog(), FilterSettings(setOf(familyKey))))
    }

    @Test
    fun deselectAllRealSourcesKeepsShadowOnlyPerson() {
        val catalog = catalog()
        val settings = FilterSettings(deselectedLeaves = ContactFilter.deselectAll(catalog.accounts))
        // חני exists only in WhatsApp: no source to deselect, she stays (documented).
        assertEquals(setOf("חני כהן"), shownNames(catalog, settings))
        val snap = ContactVisibility.snapshot(catalog, settings)
        assertEquals(1, snap.shownCount)
        assertEquals(5, snap.totalCount)
    }

    @Test
    fun excludedNameWinsOverEverything() {
        val settings = FilterSettings(excludedNames = listOf("דנה כהן", "חני כהן"))
        assertEquals(setOf("יוסי לוי", "משה כהן"), shownNames(catalog(), settings))
        // Normalized matching: niqqud / case.
        assertTrue(ContactFilter.isExcluded("דָּנָה כהן", emptyList(), setOf(ContactFilter.normalizeName("דנה כהן"))))
        assertFalse(ContactFilter.isExcluded("דנה לוי", emptyList(), setOf(ContactFilter.normalizeName("דנה כהן"))))
    }

    @Test
    fun hasPhoneOnlyKeepsLandlineOnlyAndHidesPhoneless() {
        val snap = ContactVisibility.snapshot(catalog(), FilterSettings(hasPhoneOnly = true))
        // משה (landline only) stays shown and dialable; רות (no number) is hidden.
        assertEquals(
            setOf("דנה כהן", "יוסי לוי", "משה כהן", "חני כהן"),
            snap.entries.map { it.displayName }.toSet(),
        )
        assertTrue(snap.entries.any { it.displayName == "משה כהן" && it.number == "03-3333333" })
        assertEquals(4, snap.shownCount)
        assertEquals(5, snap.totalCount)
    }

    @Test
    fun phonelessShownAndCountedWhenSwitchOff() {
        val snap = ContactVisibility.snapshot(catalog(), FilterSettings())
        // רות is shown/counted but produces no dial entry (nothing to dial).
        assertEquals(5, snap.shownCount)
        assertEquals(5, snap.totalCount)
        assertFalse(snap.entries.any { it.displayName == "רות כהן" })
        // Phoneless shadow-only contact never enters the model at all.
        assertFalse(catalog().persons.any { it.displayName == "צל בלי מספר" })
    }

    @Test
    fun hasPhoneOnlyDoesNotChangeDialChoice() {
        val g = copy(1, "me@gmail.com", "com.google")
        val catalog = ContactCatalogBuilder.build(
            listOf(
                phone(1, g.rawId, "דנה כהן", "03-1111111", type = 1, superPrimary = true),
                phone(1, g.rawId, "דנה כהן", "050-1111111"),
            ),
            listOf(g), emptyMap(), emptyMap(),
        )
        // The user's default (landline) is the dial target, switch on or off.
        assertEquals(
            listOf("03-1111111"),
            ContactVisibility.snapshot(catalog, FilterSettings()).entries.map { it.number },
        )
        assertEquals(
            listOf("03-1111111"),
            ContactVisibility.snapshot(catalog, FilterSettings(hasPhoneOnly = true))
                .entries.map { it.number },
        )
    }

    @Test
    fun countsMatchWhatRecognitionSees() {
        val catalog = catalog()
        val cases = listOf(
            FilterSettings(),
            FilterSettings(setOf(familyKey)),
            FilterSettings(setOf(workKey), excludedNames = listOf("דנה כהן")),
            FilterSettings(hasPhoneOnly = true),
            FilterSettings(setOf(localUngrouped), hasPhoneOnly = true),
            FilterSettings(ContactFilter.deselectAll(catalog.accounts), hasPhoneOnly = true),
        )
        for (settings in cases) {
            val snap = ContactVisibility.snapshot(catalog, settings)
            // Shown count == distinct people behind the dial entries, plus visible
            // phoneless people when the switch is off (they have nothing to dial).
            val dialableShown = snap.entries.map { it.personId }.toSet().size
            if (settings.hasPhoneOnly) {
                assertEquals(snap.shownCount, dialableShown)
            } else {
                assertTrue(snap.shownCount >= dialableShown)
            }
            assertEquals(catalog.persons.size, snap.totalCount)
        }
    }

    @Test
    fun accountBadgesReflectOtherRules() {
        // With has-phone-only on, רות (no number, משפחה) no longer counts in badges;
        // משה (landline only, עבודה) still does.
        val snap = ContactVisibility.snapshot(catalog(), FilterSettings(hasPhoneOnly = true))
        val google = snap.accounts.single { it.key == googleKey }
        assertEquals(3, google.contactCount) // דנה + יוסי + משה
        val byTitle = google.labels.associate { it.title to it.contactCount }
        assertEquals(mapOf("משפחה" to 1, "עבודה" to 2), byTitle)
        // Excluding דנה drops her from the badge too.
        val snap2 = ContactVisibility.snapshot(catalog(), FilterSettings(excludedNames = listOf("דנה כהן")))
        val google2 = snap2.accounts.single { it.key == googleKey }
        assertEquals(3, google2.contactCount) // יוסי + משה + רות
        assertEquals(1, google2.labels.single { it.title == "משפחה" }.contactCount) // רות
    }

    @Test
    fun selectionChangedDuringLoadAppliesToLoadedCatalog() {
        // The cache filters the finished load with the CURRENT prefs (onLoadFinished),
        // and applyFilter re-filters the same catalog: both are this one function, so a
        // change made mid-load is what the finished load serves.
        val catalog = catalog()
        val atLoadStart = FilterSettings()
        val changedMidLoad = FilterSettings(setOf(familyKey), hasPhoneOnly = true)
        assertEquals(5, ContactVisibility.snapshot(catalog, atLoadStart).shownCount)
        val served = ContactVisibility.snapshot(catalog, changedMidLoad)
        assertEquals(
            setOf("יוסי לוי", "משה כהן", "חני כהן"),
            served.entries.map { it.displayName }.toSet(),
        )
    }

    @Test
    fun toggleHelpers() {
        val google = catalog().accounts.single { it.key == googleKey }
        assertEquals(AccountSelection.ALL, ContactFilter.accountSelection(google, emptySet()))
        val off = ContactFilter.toggleAccount(google, emptySet())
        assertEquals(google.labels.map { it.key }.toSet(), off)
        assertEquals(AccountSelection.NONE, ContactFilter.accountSelection(google, off))
        assertEquals(AccountSelection.PARTIAL, ContactFilter.accountSelection(google, setOf(familyKey)))
        assertEquals(emptySet<String>(), ContactFilter.toggleAccount(google, setOf(familyKey)))
        assertEquals(emptySet<String>(), ContactFilter.selectAll())
        val label = google.labels.first()
        assertEquals(setOf(label.key), ContactFilter.toggleLabel(label, emptySet()))
        assertEquals(emptySet<String>(), ContactFilter.toggleLabel(label, setOf(label.key)))
    }

    @Test
    fun storedKeyMigrationClassification() {
        // 0.30 migration drops deselected leaves of shadow accounts, keeps real ones.
        val waLeaf = ContactFilter.ungroupedKey(ContactFilter.accountKey("050", "com.whatsapp"))
        assertTrue(AccountKinds.isShadow(ContactFilter.accountTypeOfKey(waLeaf)))
        assertFalse(AccountKinds.isShadow(ContactFilter.accountTypeOfKey(familyKey)))
        assertFalse(AccountKinds.isShadow(ContactFilter.accountTypeOfKey(localUngrouped)))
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
    fun localAccountDetectionAndTitles() {
        assertTrue(ContactFilter.isLocalAccount(null, null))
        assertTrue(ContactFilter.isLocalAccount("", ""))
        assertFalse(ContactFilter.isLocalAccount("me@gmail.com", "com.google"))
        assertEquals("מקומי (במכשיר)", ContactFilter.accountTitle(null, null))
        assertEquals("Google", ContactFilter.typeLabel("me@gmail.com", "com.google"))
        assertEquals("com.example.sync", ContactFilter.typeLabel("x", "com.example.sync"))
    }
}
