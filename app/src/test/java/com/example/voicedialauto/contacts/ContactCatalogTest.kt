package com.example.voicedialauto.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 0.30 contact model (SPEC §6a): identity from real accounts only, shadow
 * accounts (WhatsApp/Telegram/Me) ignored and never shown, mobile detection.
 */
class ContactCatalogTest {

    private var rawSeq = 0L
    private fun copy(
        contactId: Long,
        accountName: String?,
        accountType: String?,
        groups: Set<Long> = emptySet(),
    ) = RawCopy(++rawSeq, contactId, accountName, accountType, groups)

    private fun phone(
        contactId: Long,
        rawId: Long?,
        name: String,
        number: String,
        type: Int? = MobileNumbers.TYPE_MOBILE,
        customLabel: String? = null,
        superPrimary: Boolean = false,
    ) = RawPhone(contactId, rawId, name, number, type, "", customLabel, superPrimary)

    private fun build(
        phones: List<RawPhone>,
        copies: List<RawCopy>,
        groups: Map<Long, String> = emptyMap(),
    ) = ContactCatalogBuilder.build(phones, copies, groups, emptyMap())

    @Test
    fun shadowCopiesAreIgnoredEntirely() {
        // Same person in Google + WhatsApp + Telegram + Me, each its own contactId.
        val g = copy(1, "me@gmail.com", "com.google")
        val wa = copy(2, "0501234567", "com.whatsapp")
        val tg = copy(3, "Dana", "org.telegram.messenger")
        val me = copy(4, "me", "com.nfo.me.android")
        val catalog = build(
            listOf(
                phone(1, g.rawId, "דנה כהן", "050-1234567"),
                phone(1, g.rawId, "דנה כהן", "03-7654321", type = 1), // home, real
                phone(2, wa.rawId, "דנה כהן", "0501234567"),
                phone(2, wa.rawId, "דנה כהן", "052-9999999"), // shadow-only number
                phone(3, tg.rawId, "דנה כהן", "+972501234567"),
                phone(4, me.rawId, "דנה כהן Me", "0501234567"),
            ),
            listOf(g, wa, tg, me),
        )
        val person = catalog.persons.single()
        assertEquals("דנה כהן", person.displayName)
        assertFalse(person.shadowOnly)
        assertEquals(0, catalog.shadowOnlyCount)
        // Numbers come from the real copy only; the WhatsApp-only number is gone.
        assertEquals(
            setOf("0501234567", "037654321"),
            person.numbers.map { NumberSelector.digits(it.number) }.toSet(),
        )
        // Sources and the account tree contain the real account only.
        assertEquals(
            setOf(ContactFilter.ungroupedKey(ContactFilter.accountKey("me@gmail.com", "com.google"))),
            person.sourceLeafKeys,
        )
        assertEquals(listOf("me@gmail.com"), catalog.accounts.map { it.title })
        assertEquals(1, catalog.accounts.single().contactCount)
    }

    @Test
    fun shadowCopyInsideAggregatedContactIsIgnored() {
        // Android aggregated Google + WhatsApp raw copies under one contactId.
        val g = copy(1, "me@gmail.com", "com.google")
        val wa = copy(1, "0501234567", "com.whatsapp")
        val catalog = build(
            listOf(
                phone(1, g.rawId, "דנה כהן", "03-7654321", type = 1),
                phone(1, wa.rawId, "דנה כהן", "050-1234567"),
            ),
            listOf(g, wa),
        )
        val person = catalog.persons.single()
        assertEquals(listOf("037654321"), person.numbers.map { NumberSelector.digits(it.number) })
        assertFalse(person.hasMobile)
        assertEquals(1, catalog.accounts.size)
    }

    @Test
    fun shadowOnlyPersonStaysWithNoSources() {
        val wa = copy(7, "0521111111", "com.whatsapp")
        val g = copy(8, "me@gmail.com", "com.google")
        val catalog = build(
            listOf(
                phone(7, wa.rawId, "יוסי לוי", "052-1111111"),
                phone(8, g.rawId, "דנה כהן", "050-1234567"),
            ),
            listOf(wa, g),
        )
        assertEquals(2, catalog.persons.size)
        assertEquals(1, catalog.shadowOnlyCount)
        val yossi = catalog.persons.single { it.displayName == "יוסי לוי" }
        assertTrue(yossi.shadowOnly)
        assertTrue(yossi.sourceLeafKeys.isEmpty())
        // The shadow account is not in the tree at all.
        assertEquals(listOf("me@gmail.com"), catalog.accounts.map { it.title })
    }

    @Test
    fun realCopyWithoutNumberBorrowsShadowNumber() {
        // Google copy has the name only; the number sits on the WhatsApp copy of the
        // same aggregated contact. The person must not vanish, source stays Google.
        val g = copy(1, "me@gmail.com", "com.google")
        val wa = copy(1, "0501234567", "com.whatsapp")
        val catalog = build(
            listOf(phone(1, wa.rawId, "דנה כהן", "050-1234567")),
            listOf(g, wa),
        )
        val person = catalog.persons.single()
        assertFalse(person.shadowOnly)
        assertEquals(listOf("0501234567"), person.numbers.map { NumberSelector.digits(it.number) })
        assertEquals(1, person.sourceLeafKeys.size)
    }

    @Test
    fun samePersonInTwoRealAccountsMerges() {
        val g = copy(1, "me@gmail.com", "com.google", groups = setOf(10))
        val local = copy(2, null, null)
        val catalog = build(
            listOf(
                phone(1, g.rawId, "דנה כהן", "050-1234567"),
                phone(2, local.rawId, "דנה כהן", "+972501234567"),
                phone(2, local.rawId, "דנה כהן", "03-7654321", type = 1),
            ),
            listOf(g, local),
            groups = mapOf(10L to "משפחה"),
        )
        val person = catalog.persons.single()
        assertEquals(2, person.numbers.size)
        assertEquals(2, person.sourceLeafKeys.size) // Google/משפחה + local/ungrouped
        assertEquals(2, catalog.accounts.size)
        assertTrue(catalog.accounts.all { it.contactCount == 1 })
    }

    @Test
    fun sharedNumberWithDifferentNamesDoesNotMerge() {
        // Shared home line: father and mother are two people with the same number.
        val g1 = copy(1, "me@gmail.com", "com.google")
        val g2 = copy(2, "me@gmail.com", "com.google")
        val catalog = build(
            listOf(
                phone(1, g1.rawId, "אבא כהן", "03-7654321", type = 1),
                phone(1, g1.rawId, "אבא כהן", "050-1111111"),
                phone(2, g2.rawId, "אמא כהן", "03-7654321", type = 1),
                phone(2, g2.rawId, "אמא כהן", "052-2222222"),
            ),
            listOf(g1, g2),
        )
        assertEquals(2, catalog.persons.size)
        assertTrue(catalog.persons.all { it.numbers.size == 2 })
    }

    @Test
    fun sameNameDifferentNumbersStaySeparate() {
        val g1 = copy(1, "me@gmail.com", "com.google")
        val g2 = copy(2, "me@gmail.com", "com.google")
        val catalog = build(
            listOf(
                phone(1, g1.rawId, "משה כהן", "050-1111111"),
                phone(2, g2.rawId, "משה כהן", "052-2222222"),
            ),
            listOf(g1, g2),
        )
        assertEquals(2, catalog.persons.size)
    }

    @Test
    fun labelCountsAreDistinctPeople() {
        // דנה in two labels of one account: counted in each label, once in the account.
        val g1 = copy(1, "me@gmail.com", "com.google", groups = setOf(10, 11))
        val g2 = copy(2, "me@gmail.com", "com.google", groups = setOf(10))
        val g3 = copy(3, "me@gmail.com", "com.google")
        val catalog = build(
            listOf(
                phone(1, g1.rawId, "דנה כהן", "050-1111111"),
                phone(2, g2.rawId, "יוסי לוי", "052-2222222"),
                phone(3, g3.rawId, "משה כהן", "053-3333333"),
            ),
            listOf(g1, g2, g3),
            groups = mapOf(10L to "משפחה", 11L to "עבודה"),
        )
        val account = catalog.accounts.single()
        assertEquals(3, account.contactCount)
        val byTitle = account.labels.associate { it.title to it.contactCount }
        assertEquals(mapOf("משפחה" to 2, "עבודה" to 1, "ללא תגית" to 1), byTitle)
    }

    @Test
    fun unknownSourcesFailOpen() {
        // Source loading failed entirely: people from numbers alone, no sources.
        val catalog = build(
            listOf(phone(1, null, "דנה כהן", "050-1234567")),
            copies = emptyList(),
        )
        val person = catalog.persons.single()
        assertTrue(person.sourceLeafKeys.isEmpty())
        assertFalse(person.shadowOnly)
        assertTrue(catalog.accounts.isEmpty())
    }

    @Test
    fun mobileDetection() {
        // Provider type wins.
        assertTrue(MobileNumbers.isMobile("03-7654321", MobileNumbers.TYPE_MOBILE, null))
        assertTrue(MobileNumbers.isMobile("03-7654321", MobileNumbers.TYPE_WORK_MOBILE, null))
        // Explicit non-mobile type wins over an 05x prefix.
        assertFalse(MobileNumbers.isMobile("050-1234567", 1, null)) // TYPE_HOME
        assertFalse(MobileNumbers.isMobile("050-1234567", 3, null)) // TYPE_WORK
        // No type: Israeli mobile pattern.
        assertTrue(MobileNumbers.isMobile("050-1234567", MobileNumbers.TYPE_OTHER, null))
        assertTrue(MobileNumbers.isMobile("+972-52-1234567", null, null))
        assertTrue(MobileNumbers.isMobile("972501234567", MobileNumbers.TYPE_CUSTOM, ""))
        assertFalse(MobileNumbers.isMobile("03-7654321", MobileNumbers.TYPE_OTHER, null))
        assertFalse(MobileNumbers.isMobile("050-123456", null, null)) // too short
        assertFalse(MobileNumbers.isMobile("072-1234567", null, null)) // not 05x
        // Custom label saying mobile.
        assertTrue(MobileNumbers.isMobile("03-7654321", MobileNumbers.TYPE_CUSTOM, "נייד"))
        assertTrue(MobileNumbers.isMobile("03-7654321", MobileNumbers.TYPE_CUSTOM, "Mobile"))
    }

    @Test
    fun shadowClassification() {
        assertTrue(AccountKinds.isShadow("com.whatsapp"))
        assertTrue(AccountKinds.isShadow("com.whatsapp.w4b"))
        assertTrue(AccountKinds.isShadow("org.telegram.messenger"))
        assertTrue(AccountKinds.isShadow("com.nfo.me.android"))
        assertFalse(AccountKinds.isShadow("com.google"))
        assertFalse(AccountKinds.isShadow(null))
        assertFalse(AccountKinds.isShadow(""))
        assertFalse(AccountKinds.isShadow("com.android.contacts.sim"))
        assertFalse(AccountKinds.isShadow("com.example.sync")) // unknown = real, shown
    }
}
