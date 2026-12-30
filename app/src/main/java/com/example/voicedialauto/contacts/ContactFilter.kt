package com.example.voicedialauto.contacts

/**
 * Settings-side helpers for the contact filter (SPEC §6a): stable source keys, account
 * titles, checkbox toggling and the exclusion list. The model itself is
 * [ContactCatalogBuilder]; who is visible is decided only by [ContactVisibility].
 *
 * Selection is stored as the set of *deselected* leaves. Empty (the default) means
 * everything is shown, exactly like before this feature existed. A new account/label
 * that appears later is therefore shown until the user deselects it. Shadow accounts
 * (WhatsApp/Telegram/Me/…) never appear here at all.
 */
data class LabelSource(
    /** Stable key stored in prefs: account key + group id (or the ungrouped marker). */
    val key: String,
    val title: String,
    /** Distinct people in this label passing the other filter rules (see ContactVisibility). */
    val contactCount: Int,
    val isUngrouped: Boolean = false,
)

data class AccountSource(
    /** Stable key stored in prefs: account type + account name. */
    val key: String,
    /** Display name (account name, or the local-device label). */
    val title: String,
    /** Friendly account type for the subtitle ("Google", raw type, …). */
    val typeLabel: String,
    val isLocal: Boolean,
    /** Distinct people in this account (a person in two labels counts once). */
    val contactCount: Int,
    /** Labels with at least one person, plus the ungrouped leaf when present. */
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

    /** Account type embedded in a stored leaf/account key (first segment). */
    fun accountTypeOfKey(key: String): String = key.substringBefore(SEP)

    fun isLocalAccount(accountName: String?, accountType: String?): Boolean =
        accountName.isNullOrBlank() && accountType.isNullOrBlank()

    /** Friendly type label; unknown types are shown as-is so nothing is hidden. */
    fun typeLabel(accountName: String?, accountType: String?): String = when {
        isLocalAccount(accountName, accountType) -> "מקומי במכשיר"
        accountType == "com.google" -> "Google"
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
