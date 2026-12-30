package com.example.voicedialauto.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactDedupeTest {
    @Test fun accountTagsAreStripped() {
        assertEquals("משה כהן", ContactDedupe.cleanName("משה כהן Me"))
        assertEquals("משה כהן", ContactDedupe.cleanName("meapi - משה כהן"))
        assertEquals("Dana Levi", ContactDedupe.cleanName("Dana Levi (me)"))
        assertEquals("Me", ContactDedupe.cleanName("Me"))              // nothing would remain
        assertEquals("Ami Cohen", ContactDedupe.cleanName("Ami Cohen"))  // a real name stays
        assertEquals("Dana-Lee", ContactDedupe.cleanName("Dana-Lee"))   // capitalised: not a tag
    }

    @Test fun afterCatalogExactFullNameIsSingleMatch() {
        // Google person + Me/WhatsApp shadow copies + two other משה: the shadow copies
        // are ignored, so the exact full name matches exactly one person.
        var raw = 0L
        fun copy(id: Long, type: String?) = RawCopy(++raw, id, "x", type)
        val copies = listOf(
            copy(1, "com.google"), copy(2, "com.nfo.me.android"),
            copy(3, "com.whatsapp"), copy(4, "com.google"), copy(5, "com.google"),
        )
        fun phone(id: Long, name: String, number: String) =
            RawPhone(id, copies[id.toInt() - 1].rawId, name, number, MobileNumbers.TYPE_MOBILE)
        val catalog = ContactCatalogBuilder.build(
            listOf(
                phone(1, "משה כהן", "0501234567"),
                phone(2, "משה כהן Me", "0501234567"),
                phone(3, "meapi - משה כהן", "+972501234567"),
                phone(4, "משה כהנא", "0507777777"),
                phone(5, "משה לוי", "0508888888"),
            ),
            copies, emptyMap(), emptyMap(),
        )
        assertEquals(3, catalog.persons.size)
        val entries = ContactVisibility.snapshot(catalog, FilterSettings()).entries
        val r = ContactMatcher().match(listOf("משה כהן"), entries)
        assertTrue("got $r", r is ContactMatcher.Result.Single)
        assertEquals("משה כהן", (r as ContactMatcher.Result.Single).match.contact.displayName)
    }

    @Test fun firstNameOnlyRanksExactTokenFirst() {
        val list = listOf(
            ContactEntry(1, "משהלה ברק", "0501000001"),
            ContactEntry(2, "משה כהן", "0501000002"),
            ContactEntry(3, "מושה דוד", "0501000003"),
            ContactEntry(4, "משה לוי", "0501000004"),
        )
        val ranked = ContactMatcher().rank(listOf("משה"), list).map { it.contact.displayName }
        assertEquals(setOf("משה כהן", "משה לוי"), ranked.take(2).toSet())
    }
}
