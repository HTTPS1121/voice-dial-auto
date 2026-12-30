package com.example.voicedialauto.contacts

/**
 * Name cleanup for account copies ("משה כהן", "משה כהן Me", "meapi - משה כהן").
 * Identity itself is built by [ContactCatalogBuilder] (SPEC §6a); this only strips
 * account tags from a display name: a lowercase latin tag + separator in front
 * ("meapi - …", "wa: …") and a trailing "Me" / "(me)" — only when a real name remains.
 */
object ContactDedupe {
    private val PREFIX_TAG = Regex("^\\s*[a-z][a-z0-9_.]{1,15}\\s*[-–—:|]\\s*(?=\\S)")
    private val SUFFIX_ME = Regex("\\s+[(\\[]?(?:Me|me|ME)[)\\]]?\\s*$")

    fun cleanName(name: String): String {
        var n = name.trim()
        PREFIX_TAG.find(n)?.let { m -> n.substring(m.range.last + 1).trim().takeIf { it.any(Char::isLetter) }?.let { n = it } }
        SUFFIX_ME.find(n)?.let { m -> n.substring(0, m.range.first).trim().takeIf { it.any(Char::isLetter) }?.let { n = it } }
        return n
    }

    /** Last 9 digits, so 050…, +97250… and 050-… are the same number. */
    fun numberKey(number: String): String {
        val d = NumberSelector.digits(number)
        return if (d.length > 9) d.takeLast(9) else d
    }
}
