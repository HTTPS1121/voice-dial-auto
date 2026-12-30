package com.example.voicedialauto.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Visibility rules (SPEC §6a): one function for recognition, lists and counts.
 * Deselecting a source hides its people with no bypass through another real copy;
 * shadow accounts are not sources at all; mobile-only hides landline-only people
 * and dials the mobile.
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
     */
    private fun catalog(): ContactCatalog {
        val g1 = copy(1, "me@gmail.com", "com.google", setOf(10))
        val g2 = copy(2, "me@gmail.com", "com.google", setOf(11))
        val l2 = copy(3, null, null)
        val g4 = copy(4, "me@gmail.com", "com.google", setOf(11))
        val wa5 = copy(5, "0544444444", "com.whatsapp")
        return ContactCatalogBuilder.build(
            phones = listOf(
                phone(1, g1.rawId, "דנה כהן", "050-1111111"),
                phone(1, g1.rawId, "דנה כהן", "03-1111111", type = 1),
                phone(2, g2.rawId, "יוסי לוי", "052-2222222"),
                phone(3, l2.rawId, "יוסי לוי", "052-2222222"),
                phone(4, g4.rawId, "משה כהן", "03-3333333", type = 1),
                phone(5, wa5.rawId, "חני כהן", "054-4444444"),
            ),
            copies = listOf(g1, g2, l2, g4, wa5),
            groupTitles = mapOf(10L to "משפחה", 11L to "עבודה"),
            aliasesByContactId = emptyMap(),
        )
    }

    private fun shownNames(catalog: ContactCatalog, settings: FilterSettings): Set<String> =
        ContactVisibility.snapshot(catalog, settings).entries.map { it.displayName }.toSet()

    @Test
    fun defaultShowsEveryone() {
        val snap = ContactVisibility.snapshot(catalog(), FilterSettings())
        assertEquals(4, snap.shownCount)
        assertEquals(4, snap.totalCount)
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
        assertEquals(4, snap.totalCount)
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
    fun mobileOnlyHidesLandlineOnlyAndDialsMobile() {
        val snap = ContactVisibility.snapshot(catalog(), FilterSettings(mobileOnly = true))
        assertEquals(setOf("דנה כהן", "יוסי לוי", "חני כהן"), snap.entries.map { it.displayName }.toSet())
        assertEquals(3, snap.shownCount)
        assertEquals(4, snap.totalCount)
        // Every dial entry is a mobile number.
        assertTrue(snap.entries.all { it.isMobile })
        assertTrue(snap.entries.all { MobileNumbers.isIsraeliMobile(it.number) })
    }

    @Test
    fun mobileOnlyDialsMobileEvenWhenDefaultIsLandline() {
        val g = copy(1, "me@gmail.com", "com.google")
        val catalog = ContactCatalogBuilder.build(
            listOf(
                phone(1, g.rawId, "דנה כהן", "03-1111111", type = 1, superPrimary = true),
                phone(1, g.rawId, "דנה כהן", "050-1111111"),
            ),
            listOf(g), emptyMap(), emptyMap(),
        )
        // Off: the user's default (landline) is the dial target, as before.
        val off = ContactVisibility.snapshot(catalog, FilterSettings())
        assertEquals(listOf("03-1111111"), off.entries.map { it.number })
        // On: dialing goes to the mobile.
        val on = ContactVisibility.snapshot(catalog, FilterSettings(mobileOnly = true))
        assertEquals(listOf("050-1111111"), on.entries.map { it.number })
    }

    @Test
    fun countsMatchWhatRecognitionSees() {
        val catalog = catalog()
        val cases = listOf(
            FilterSettings(),
            FilterSettings(setOf(familyKey)),
            FilterSettings(setOf(workKey), excludedNames = listOf("דנה כהן")),
            FilterSettings(mobileOnly = true),
            FilterSettings(setOf(localUngrouped), mobileOnly = true),
            FilterSettings(ContactFilter.deselectAll(catalog.accounts), mobileOnly = true),
        )
        for (settings in cases) {
            val snap = ContactVisibility.snapshot(catalog, settings)
            // Shown count == distinct people behind the dial entries.
            assertEquals(snap.shownCount, snap.entries.map { it.personId }.toSet().size)
            assertEquals(catalog.persons.size, snap.totalCount)
        }
    }

    @Test
    fun accountBadgesReflectOtherRules() {
        // With mobile-only on, משה (landline only, עבודה) no longer counts in badges.
        val snap = ContactVisibility.snapshot(catalog(), FilterSettings(mobileOnly = true))
        val google = snap.accounts.single { it.key == googleKey }
        assertEquals(2, google.contactCount) // דנה + יוסי
        val byTitle = google.labels.associate { it.title to it.contactCount }
        assertEquals(mapOf("משפחה" to 1, "עבודה" to 1), byTitle)
        // Excluding דנה drops her from the badge too.
        val snap2 = ContactVisibility.snapshot(catalog(), FilterSettings(excludedNames = listOf("דנה כהן")))
        val google2 = snap2.accounts.single { it.key == googleKey }
        assertEquals(2, google2.contactCount) // יוסי + משה
        assertEquals(0, google2.labels.single { it.title == "משפחה" }.contactCount)
    }

    @Test
    fun selectionChangedDuringLoadAppliesToLoadedCatalog() {
        // The cache filters the finished load with the CURRENT prefs (onLoadFinished),
        // and applyFilter re-filters the same catalog: both are this one function, so a
        // change made mid-load is what the finished load serves.
        val catalog = catalog()
        val atLoadStart = FilterSettings()
        val changedMidLoad = FilterSettings(setOf(familyKey), mobileOnly = true)
        assertEquals(4, ContactVisibility.snapshot(catalog, atLoadStart).shownCount)
        val served = ContactVisibility.snapshot(catalog, changedMidLoad)
        assertEquals(setOf("יוסי לוי", "חני כהן"), served.entries.map { it.displayName }.toSet())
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
