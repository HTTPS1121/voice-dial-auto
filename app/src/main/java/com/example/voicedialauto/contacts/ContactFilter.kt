package com.example.voicedialauto.contacts

/**
 * Which contacts are shown / matched for voice dialing, by account and label (group).
 *
 * Pure logic, unit-tested. Semantics (documented in SPEC.md):
 *  - Every dialable contact belongs to one or more "leaves": a label (group) inside an
 *    account, or the account's "ungrouped" leaf when that account copy has no label.
 *  - Selection is stored as the set of *deselected* leaves. Empty (the default) means
 *    everything is shown, exactly like before this feature existed. A new account/label
 *    that appears later is therefore shown until the user deselects it.
 *  - Explicit deselect hides: a contact is visible only when NONE of its leaves is
 *    deselected. A contact copied across accounts/labels (Google + WhatsApp/Telegram/Me
 *    copies are merged by dedupe, unioning their leaves) is hidden as soon as the user
 *    deselects any label/account it belongs to — that is what the user expects when
 *    unticking a label ("לא אמור להופיע", 0.28 bug report). Exclusions also always win.
 *  - A contact whose sources are unknown (empty leaf set, e.g. a partial load) fails
 *    open and stays visible, so a loading glitch can never hide the whole address book.
 */
data class LabelSource(
    /** Stable key stored in prefs: account key + group id (or the ungrouped marker). */
    val key: String,
    val title: String,
    /** Distinct dialable contacts (with a phone number) carrying this label. */
    val contactCount: Int,
    val isUngrouped: Boolean = false,
)

data class AccountSource(
    /** Stable key stored in prefs: account type + account name. */
    val key: String,
    /** Display name (account name, or the local-device label). */
    val title: String,
    /** Friendly account type for the subtitle ("Google", "WhatsApp", raw type, …). */
    val typeLabel: String,
    val isLocal: Boolean,
    /** Distinct dialable contacts in this account (a contact in two labels counts once). */
    val contactCount: Int,
    /** Labels with at least one dialable contact, plus the ungrouped leaf when present. */
    val labels: List<LabelSource>,
) {
    /** Real labels only (without the ungrouped leaf) — drives the expand affordance. */
    val realLabels: List<LabelSource> get() = labels.filter { !it.isUngrouped }
}

enum class AccountSelection { ALL, NONE, PARTIAL }

object ContactFilter {

    const val UNGROUPED_MARKER = "#ungrouped"
    private const val SEP = "\n"

    fun accountKey(accountName: String?, accountType: String?): String =
        (accountType ?: "") + SEP + (accountName ?: "")

    fun labelKey(accountKey: String, groupId: Long): String = "$accountKey$SEP#g$groupId"

    fun ungroupedKey(accountKey: String): String = "$accountKey$SEP$UNGROUPED_MARKER"

    fun isLocalAccount(accountName: String?, accountType: String?): Boolean =
        accountName.isNullOrBlank() && accountType.isNullOrBlank()

    /** Friendly type label; unknown types are shown as-is so nothing is hidden. */
    fun typeLabel(accountName: String?, accountType: String?): String = when {
        isLocalAccount(accountName, accountType) -> "מקומי במכשיר"
        accountType == "com.google" -> "Google"
        accountType == "com.whatsapp" || accountType == "com.whatsapp.w4b" -> "WhatsApp"
        accountType == "org.telegram.messenger" -> "Telegram"
        accountType == "com.samsung.android.contacts" -> "Samsung"
        accountType == "com.android.contacts.sim" || accountType == "com.android.sim" -> "SIM"
        accountType == "com.microsoft.office.outlook" -> "Outlook"
        accountType.isNullOrBlank() -> "מקומי במכשיר"
        else -> accountType
    }

    fun accountTitle(accountName: String?, accountType: String?): String = when {
        !accountName.isNullOrBlank() -> accountName
        isLocalAccount(accountName, accountType) -> "מקומי (במכשיר)"
        accountType == "com.android.contacts.sim" || accountType == "com.android.sim" -> "כרטיס SIM"
        else -> typeLabel(accountName, accountType)
    }

    fun accountSelection(account: AccountSource, deselected: Set<String>): AccountSelection {
        if (account.labels.isEmpty()) return AccountSelection.ALL
        val selected = account.labels.count { it.key !in deselected }
        return when {
            selected == 0 -> AccountSelection.NONE
            selected == account.labels.size -> AccountSelection.ALL
            else -> AccountSelection.PARTIAL
        }
    }

    /** Checkbox tap on an account: all-selected → deselect all; otherwise select all. */
    fun toggleAccount(
        account: AccountSource,
        deselected: Set<String>,
    ): Set<String> = if (accountSelection(account, deselected) == AccountSelection.ALL) {
        deselected + account.labels.map { it.key }
    } else {
        deselected - account.labels.map { it.key }.toSet()
    }

    fun toggleLabel(label: LabelSource, deselected: Set<String>): Set<String> =
        if (label.key in deselected) deselected - label.key else deselected + label.key

    fun selectAll(): Set<String> = emptySet()

    fun deselectAll(accounts: List<AccountSource>): Set<String> =
        accounts.flatMap { it.labels }.map { it.key }.toSet()

    /** Normalized form used for exclusion matching (niqqud/final letters/case-insensitive). */
    fun normalizeName(name: String): String =
        TextNormalizer.normalize(ContactDedupe.cleanName(name))

    fun isExcluded(
        displayName: String,
        aliases: List<String>,
        excludedNormalized: Set<String>,
    ): Boolean {
        if (excludedNormalized.isEmpty()) return false
        if (normalizeName(displayName) in excludedNormalized) return true
        return aliases.any { normalizeName(it) in excludedNormalized }
    }

    fun isVisible(
        leafKeys: Set<String>,
        displayName: String,
        aliases: List<String>,
        deselected: Set<String>,
        excludedNormalized: Set<String>,
    ): Boolean {
        if (isExcluded(displayName, aliases, excludedNormalized)) return false
        if (leafKeys.isEmpty()) return true // unknown sources: fail open
        return leafKeys.none { it in deselected }
    }

    fun filter(
        entries: List<ContactEntry>,
        deselected: Set<String>,
        excludedNames: List<String>,
    ): List<ContactEntry> {
        if (deselected.isEmpty() && excludedNames.isEmpty()) return entries
        val excluded = excludedNames.map { normalizeName(it) }.filter { it.isNotEmpty() }.toSet()
        return entries.filter {
            isVisible(it.sourceLeafKeys, it.displayName, it.aliases, deselected, excluded)
        }
    }

    /**
     * Distinct contacts in a dial-entry list. Entries are per-number (a contact with two
     * selected numbers has two entries), so entry count is NOT a contact count — the
     * "מוצגים X מתוך Y" line must use this, matching the per-account/label counts.
     */
    fun distinctContactCount(entries: List<ContactEntry>): Int =
        entries.mapTo(HashSet()) { it.contactId }.size

    /**
     * Adds a name to the exclusion list. Returns the new list, or null when the name is
     * blank or already present (compared normalized, so "דנה כהן" twice / with niqqud
     * is one entry). The user's own spelling is kept for display.
     */
    fun addExclusion(current: List<String>, rawName: String): List<String>? {
        val name = rawName.trim().replace(Regex("\\s+"), " ")
        val normalized = normalizeName(name)
        if (normalized.isEmpty()) return null
        if (current.any { normalizeName(it) == normalized }) return null
        return current + name
    }
}
