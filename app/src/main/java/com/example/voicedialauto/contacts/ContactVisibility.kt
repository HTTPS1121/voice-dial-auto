package com.example.voicedialauto.contacts

/**
 * The one visibility function (SPEC §6a). Matching (phone + car), lists, the Settings
 * counts and the match test all consume [snapshot] — there is no second filter anywhere,
 * so the counts on screen always match what recognition sees.
 *
 * A person is visible iff ALL of these hold:
 *  1. their name (or an alias) is not on the exclusion list;
 *  2. none of their sources is explicitly deselected — deselecting an account/label
 *     hides everyone who belongs to it, even if they also belong to another selected
 *     account/label (no bypass through another copy). A person with no sources
 *     (shadow-only, or sources unknown after a partial load) always passes this rule;
 *  3. when [FilterSettings.hasPhoneOnly] is on, they have at least one phone number
 *     of ANY kind (mobile, home/landline, work, …). A landline is a valid number to
 *     dial and is never hidden by this switch; only people with no number at all are.
 *
 * Dial numbers for a visible person are chosen as before (default > single mobile >
 * every number as its own row), landlines included.
 */
data class FilterSettings(
    /** Deselected (real account, label) leaves. Empty = everything shown. */
    val deselectedLeaves: Set<String> = emptySet(),
    val excludedNames: List<String> = emptyList(),
    /** Show/match only people who have some phone number to dial. Default off. */
    val hasPhoneOnly: Boolean = false,
) {
    val isActive: Boolean
        get() = deselectedLeaves.isNotEmpty() || excludedNames.isNotEmpty() || hasPhoneOnly
}

object ContactVisibility {

    /** What every consumer sees for one catalog + settings pair. */
    data class Snapshot(
        /** Dial entries for visible people — the list matching runs against. */
        val entries: List<ContactEntry>,
        /** Visible people. With hasPhoneOnly off this can include people with no
         *  number at all: they are shown/counted but produce no dial entries. */
        val shownCount: Int,
        /** All people in the catalog. */
        val totalCount: Int,
        /**
         * Real-account tree for Settings, counts recomputed for these settings: people
         * in the account/label who pass the OTHER rules (exclusions + has-phone-only),
         * i.e. how many people that source actually touches right now.
         */
        val accounts: List<AccountSource>,
        val shadowOnlyCount: Int,
    )

    fun snapshot(catalog: ContactCatalog, settings: FilterSettings): Snapshot {
        val excluded = settings.excludedNames
            .map { ContactFilter.normalizeName(it) }.filter { it.isNotEmpty() }.toSet()
        val candidates = catalog.persons.filter { passesOtherRules(it, settings, excluded) }
        val visible = candidates.filter { person ->
            person.sourceLeafKeys.none { it in settings.deselectedLeaves }
        }
        return Snapshot(
            entries = visible.flatMap { dialEntries(it) },
            shownCount = visible.size,
            totalCount = catalog.persons.size,
            accounts = recount(catalog.accounts, candidates),
            shadowOnlyCount = catalog.shadowOnlyCount,
        )
    }

    /** Rules 1 + 3 (everything except account/label deselection). */
    private fun passesOtherRules(
        person: Person,
        settings: FilterSettings,
        excludedNormalized: Set<String>,
    ): Boolean {
        if (ContactFilter.isExcluded(person.displayName, person.aliases, excludedNormalized)) {
            return false
        }
        if (settings.hasPhoneOnly && !person.hasPhone) return false
        return true
    }

    private fun dialEntries(person: Person): List<ContactEntry> {
        return NumberSelector.select(person.numbers).map { number ->
            ContactEntry(
                contactId = person.contactId,
                displayName = person.displayName,
                number = number.number,
                numberLabel = number.label,
                aliases = person.aliases,
                personId = person.id,
                isMobile = number.isMobile,
            )
        }
    }

    /** Account/label badges = candidate people per source (see [Snapshot.accounts]). */
    private fun recount(
        accounts: List<AccountSource>,
        candidates: List<Person>,
    ): List<AccountSource> {
        if (accounts.isEmpty()) return accounts
        val personsByLeaf = HashMap<String, MutableSet<String>>()
        for (person in candidates) {
            for (leaf in person.sourceLeafKeys) {
                personsByLeaf.getOrPut(leaf) { HashSet() } += person.id
            }
        }
        return accounts.map { account ->
            val labels = account.labels.map { label ->
                label.copy(contactCount = personsByLeaf[label.key]?.size ?: 0)
            }
            account.copy(
                contactCount = labels.flatMap { personsByLeaf[it.key].orEmpty() }.toSet().size,
                labels = labels,
            )
        }
    }
}
