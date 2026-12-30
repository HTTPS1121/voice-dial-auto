package com.example.voicedialauto.scenario

import com.example.voicedialauto.contacts.ContactCatalogBuilder
import com.example.voicedialauto.contacts.ContactDedupe
import com.example.voicedialauto.contacts.ContactMatcher
import com.example.voicedialauto.contacts.ContactVisibility
import com.example.voicedialauto.contacts.FilterSettings
import com.example.voicedialauto.contacts.MobileNumbers
import com.example.voicedialauto.contacts.RawCopy
import com.example.voicedialauto.contacts.RawPhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v16: the exact contact set used in the head-unit (DHU) test run, and the three scenarios
 * from that run, checked on the pure matching layer. Since 0.30 the set is built through
 * the contact model: the Me/WhatsApp shadow copies are ignored, leaving 4 people.
 */
class HeadUnitScenarioTest {
    private val copies = listOf(
        RawCopy(1, 1, "me@gmail.com", "com.google"),
        RawCopy(2, 2, "me", "com.nfo.me.android"),
        RawCopy(3, 3, "0501111111", "com.whatsapp"),
        RawCopy(4, 4, "me@gmail.com", "com.google"),
        RawCopy(5, 5, "me@gmail.com", "com.google"),
        RawCopy(6, 6, "me@gmail.com", "com.google"),
    )
    private fun phone(id: Long, name: String, number: String) =
        RawPhone(id, id, name, number, MobileNumbers.TYPE_MOBILE)
    private val catalog = ContactCatalogBuilder.build(
        listOf(
            phone(1, "משה כהן", "050-1111111"),
            phone(2, "משה כהן Me", "050-1111111"),
            phone(3, "meapi - משה כהן", "+972501111111"),
            phone(4, "משה כהן", "052-2222222"),
            phone(5, "משה אריה כהן", "053-3333333"),
            phone(6, "חני כהן", "054-4444444"),
        ),
        copies, emptyMap(), emptyMap(),
    )
    private val list = ContactVisibility.snapshot(catalog, FilterSettings()).entries
    private val m = ContactMatcher()

    @Test fun duplicatesCollapseToOneRowPerNumber() {
        assertEquals(4, catalog.persons.size)
        assertEquals(4, list.size)
        assertEquals(
            listOf("חני כהן", "משה אריה כהן", "משה כהן", "משה כהן"),
            list.map { it.displayName }.sorted(),
        )
        assertTrue(list.none { it.displayName.contains("Me") || it.displayName.contains("meapi") })
    }

    @Test fun exactFullNameIsSingle() {
        for (h in listOf("חני כהן", "תתקשר לחני כהן", "חני כהן.")) {
            val r = m.analyze(listOf(h), list, 6, 0.5, 3).result
            assertTrue("$h -> $r", r is ContactMatcher.Result.Single)
            assertEquals("חני כהן", (r as ContactMatcher.Result.Single).match.contact.displayName)
        }
    }

    @Test fun ambiguousFullNameIsList() {
        val r = m.analyze(listOf("משה כהן"), list, 6, 0.5, 3).result
        assertTrue("got $r", r is ContactMatcher.Result.Multiple)
        val rows = (r as ContactMatcher.Result.Multiple).matches.map { it.contact }
        // Both distinct people named "משה כהן" are offered, the account copies are not.
        assertEquals(2, rows.count { it.displayName == "משה כהן" })
        assertEquals(rows.size, rows.map { ContactDedupe.numberKey(it.number) }.distinct().size)
    }
}
