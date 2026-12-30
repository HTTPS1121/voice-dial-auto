package com.example.voicedialauto.contacts

/**
 * The contact model (SPEC §6a, rebuilt in 0.30). Pure logic, unit-tested; the Android
 * layer ([ContactsRepository]) only fetches rows and hands them here.
 *
 *  - A *copy* is one RawContact in one account, with its labels. A *real* account is a
 *    normal contacts account (Google, local, SIM, Samsung, Outlook, …; unknown types
 *    count as real). A *shadow* account is a messenger/ID app sync adapter that mirrors
 *    existing contacts (WhatsApp, Telegram, Me, …): shadow accounts are never shown in
 *    Settings, are never a filter source, and their copies are ignored entirely when the
 *    person also has a real copy.
 *  - A *person* is the identity that is matched and counted. Built from real copies only:
 *    each aggregated contactId is a starting point, and two contactIds merge into one
 *    person only when they share BOTH a phone number and the same cleaned name (the same
 *    human copied into two real accounts). A shared number with different names (shared
 *    home/office line) does not merge people.
 *  - A person who exists ONLY in shadow accounts stays a normal person for matching
 *    (name/number from the only copy there is) but has no sources, so account/label
 *    selection can never hide them — only name exclusion and has-phone-only apply. Settings
 *    shows how many such people exist. If a real copy has no number at all (the number
 *    sits only on the shadow copy of the same contactId), the number is borrowed from
 *    the shadow copy so the person does not vanish; the source stays the real account.
 *  - A person's *sources* are the (real account, label) leaves of all their real copies;
 *    a copy without a label sits under its account's "ungrouped" leaf.
 *  - A person's *numbers* come from their real copies, merged by digits. Each number
 *    knows whether it is a mobile (see [MobileNumbers]).
 *  - A person with NO phone number at all (real copy, name only) is in the model too,
 *    with empty [Person.numbers]: shown and counted like everyone else, but producing
 *    no dial entries. The "רק אנשי קשר עם מספר טלפון" switch hides exactly these
 *    people; a landline-only person is dialable and never hidden by it. A phoneless
 *    shadow-only copy is ignored entirely (no number to dial, shadow account).
 *  - If source loading failed entirely (no copies), people are built from numbers alone
 *    with no sources and stay visible: a loading glitch never hides the address book.
 */

/** One RawContact copy, as fetched from ContactsContract. */
data class RawCopy(
    val rawId: Long,
    val contactId: Long,
    val accountName: String?,
    val accountType: String?,
    /** Group (label) row ids this copy belongs to; titles come via [ContactCatalog.build]. */
    val groupIds: Set<Long> = emptySet(),
)

/** One phone row, as fetched from ContactsContract. [type] is Phone.TYPE, null if absent. */
data class RawPhone(
    val contactId: Long,
    /** Owning RawContact, when the provider exposes it; null = attribute by contactId. */
    val rawId: Long?,
    val name: String,
    val number: String,
    val type: Int?,
    /** Localized type label for display ("נייד", "בית", …), or the custom label. */
    val typeLabel: String = "",
    /** Phone.LABEL (custom label text), when set. */
    val customLabel: String? = null,
    val isSuperPrimary: Boolean = false,
)

/** An aggregated contact with no phone number at all, as fetched from ContactsContract. */
data class PhonelessContact(val contactId: Long, val name: String)

/** One phone number of a person, merged across copies. */
data class ContactNumber(
    val number: String,
    val isMobile: Boolean = false,
    val isSuperPrimary: Boolean = false,
    val label: String = "",
)

/** The identity that is matched, shown and counted. See file doc. */
data class Person(
    /** Stable identity key within a load: the merged contactIds, sorted. */
    val id: String,
    /** Representative aggregated contactId (smallest merged id) for dial entries. */
    val contactId: Long,
    val displayName: String,
    val aliases: List<String> = emptyList(),
    val numbers: List<ContactNumber>,
    /** (Real account, label) leaves; empty for shadow-only / unknown-source people. */
    val sourceLeafKeys: Set<String> = emptySet(),
    /** True when the person exists only in shadow accounts (no real copy). */
    val shadowOnly: Boolean = false,
) {
    val hasMobile: Boolean get() = numbers.any { it.isMobile }

    /** Any number to dial at all — mobile, landline/home, work, anything. */
    val hasPhone: Boolean get() = numbers.isNotEmpty()
}

/** Everything one load produces: people plus the real-account tree for Settings. */
data class ContactCatalog(
    val persons: List<Person>,
    /** Real accounts only, with per-account/label person counts (pre-filter). */
    val accounts: List<AccountSource>,
    /** People who exist only in shadow accounts (always shown; see file doc). */
    val shadowOnlyCount: Int,
) {
    companion object {
        val EMPTY = ContactCatalog(emptyList(), emptyList(), 0)
    }
}

/** Real vs shadow account classification (SPEC §6a). Unknown types are real. */
object AccountKinds {
    private val SHADOW_PREFIXES = listOf(
        "com.whatsapp",              // WhatsApp / WhatsApp Business
        "org.telegram",              // Telegram
        "com.nfo.me",                // Me (caller ID)
        "meapi",                     // Me sync adapter tag seen in contact names
        "org.thoughtcrime.securesms", // Signal
        "com.viber",                 // Viber
        "com.skype",                 // Skype
        "com.facebook.orca",         // Messenger
        "com.facebook.katana",       // Facebook
        "com.imo",                   // imo
        "com.truecaller",            // Truecaller
    )

    fun isShadow(accountType: String?): Boolean {
        val t = accountType?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return false // local on device
        return SHADOW_PREFIXES.any { t == it || t.startsWith("$it.") }
    }
}

/** What counts as a mobile number (SPEC §6a). */
object MobileNumbers {
    // ContactsContract.CommonDataKinds.Phone type values (kept as ints: pure logic).
    const val TYPE_CUSTOM = 0
    const val TYPE_MOBILE = 2
    const val TYPE_OTHER = 7
    const val TYPE_WORK_MOBILE = 17

    /**
     * Mobile when the provider says so (TYPE_MOBILE / TYPE_WORK_MOBILE, or a custom
     * label saying נייד/mobile/cell). When there is no type (OTHER / custom without a
     * mobile label / absent), an Israeli mobile number (05x, 10 digits, incl. +972-5x)
     * counts. An explicit other type (home/work/fax/…) wins over the prefix: an 05x
     * number marked "home" is not a mobile.
     */
    fun isMobile(number: String, type: Int?, customLabel: String?): Boolean {
        if (type == TYPE_MOBILE || type == TYPE_WORK_MOBILE) return true
        val label = customLabel?.trim()?.lowercase().orEmpty()
        if (label.isNotEmpty() && (label.contains("נייד") || label.contains("mobile") || label.contains("cell"))) {
            return true
        }
        if (type != null && type != TYPE_OTHER && type != TYPE_CUSTOM) return false
        return isIsraeliMobile(number)
    }

    /** 05x + 7 digits, after mapping a leading 972 country code to 0. */
    fun isIsraeliMobile(number: String): Boolean {
        val d = NumberSelector.digits(number)
        return d.length == 10 && d.startsWith("05")
    }
}

object ContactCatalogBuilder {

    /**
     * Builds the catalog from fetched rows. [groupTitles] maps group row id -> title;
     * memberships pointing at unknown groups are dropped. [aliasesByContactId] are the
     * extra matchable names (nickname / given / family / phonetic) per contactId.
     */
    fun build(
        phones: List<RawPhone>,
        copies: List<RawCopy>,
        groupTitles: Map<Long, String>,
        aliasesByContactId: Map<Long, List<String>>,
        phoneless: List<PhonelessContact> = emptyList(),
    ): ContactCatalog {
        val usablePhones = phones.filter { it.number.isNotBlank() && it.name.isNotBlank() }

        val copiesByRawId = copies.associateBy { it.rawId }
        val copiesByContact = copies.groupBy { it.contactId }
        val sourcesKnown = copies.isNotEmpty()

        // Per aggregated contactId: which phones count, and whether it is shadow-only.
        // Real copy present -> only real-attributed phones (shadow copies ignored);
        // real copy but no real phone -> borrow the shadow phones' numbers;
        // only shadow copies -> shadow phones, person is shadow-only;
        // no copy info -> all phones, no sources (fail open).
        data class Node(
            val contactId: Long,
            val name: String,
            val phones: List<RawPhone>,
            val realCopies: List<RawCopy>,
            val shadowOnly: Boolean,
        )

        val nodes = usablePhones.groupBy { it.contactId }.mapNotNull { (contactId, rows) ->
            val contactCopies = copiesByContact[contactId].orEmpty()
            val realCopies = contactCopies.filter { !AccountKinds.isShadow(it.accountType) }
            fun isRealRow(row: RawPhone): Boolean {
                val copy = row.rawId?.let { copiesByRawId[it] } ?: return realCopies.isNotEmpty()
                return !AccountKinds.isShadow(copy.accountType)
            }
            val chosen = when {
                !sourcesKnown || contactCopies.isEmpty() -> rows
                realCopies.isEmpty() -> rows // shadow-only: the only copy there is
                else -> rows.filter { isRealRow(it) }.ifEmpty { rows } // borrow numbers
            }
            if (chosen.isEmpty()) return@mapNotNull null
            Node(
                contactId = contactId,
                name = chosen.first().name,
                phones = chosen,
                realCopies = realCopies,
                shadowOnly = sourcesKnown && contactCopies.isNotEmpty() && realCopies.isEmpty(),
            )
        }
        // People with no number at all: real copies only (a phoneless shadow-only copy
        // is ignored), and only when sources are known — otherwise we cannot tell a
        // real phoneless contact from a shadow mirror, and fail-open applies to
        // dialable people, not to inventing undialable ones.
        val phoneContactIds = nodes.map { it.contactId }.toSet()
        val phonelessNodes = if (!sourcesKnown) emptyList() else phoneless
            .filter { it.name.isNotBlank() && it.contactId !in phoneContactIds }
            .distinctBy { it.contactId }
            .mapNotNull { contact ->
                val realCopies = copiesByContact[contact.contactId].orEmpty()
                    .filter { !AccountKinds.isShadow(it.accountType) }
                if (realCopies.isEmpty()) return@mapNotNull null
                Node(contact.contactId, contact.name, emptyList(), realCopies, shadowOnly = false)
            }
        val allNodes = nodes + phonelessNodes
        if (allNodes.isEmpty()) return ContactCatalog.EMPTY

        // Merge nodes into people: same number AND same cleaned normalized name.
        val parent = HashMap<Long, Long>()
        fun find(x: Long): Long {
            var r = x
            while (parent.getOrDefault(r, r) != r) r = parent.getValue(r)
            var c = x
            while (parent.getOrDefault(c, c) != c) { val n = parent.getValue(c); parent[c] = r; c = n }
            return r
        }
        fun union(a: Long, b: Long) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[maxOf(ra, rb)] = minOf(ra, rb)
        }
        val byNumberAndName = HashMap<Pair<String, String>, Long>()
        for (node in allNodes) {
            val nameKey = ContactFilter.normalizeName(node.name)
            if (nameKey.isEmpty()) continue
            for (row in node.phones) {
                val key = ContactDedupe.numberKey(row.number) to nameKey
                val prev = byNumberAndName.putIfAbsent(key, node.contactId)
                if (prev != null) union(prev, node.contactId)
            }
        }

        val persons = allNodes.groupBy { find(it.contactId) }.values.map { merged ->
            // A shadow-only copy of a person who also has a real copy is absorbed and
            // contributes nothing (no numbers, no name, no sources). Only when every
            // merged copy is shadow does the person stay shadow-only.
            val group = merged.filter { !it.shadowOnly }.ifEmpty { merged }
            val contactIds = group.map { it.contactId }.sorted()
            val rows = group.flatMap { it.phones }
            // Cleanest name wins (no account tag to strip, then shortest), as in v15.
            val bestName = (rows.map { it.name } + group.map { it.name }).distinct().minWith(
                compareBy<String> { if (ContactDedupe.cleanName(it) == it.trim()) 0 else 1 }
                    .thenBy { ContactDedupe.cleanName(it).length },
            )
            val displayName = ContactDedupe.cleanName(bestName)
            val aliases = (
                (rows.map { it.name } + group.map { it.name })
                    .flatMap { listOf(it, ContactDedupe.cleanName(it)) } +
                    contactIds.flatMap { aliasesByContactId[it].orEmpty() }
                ).map { it.trim() }.filter { it.isNotBlank() && it != displayName }.distinct()
            val numbers = rows.groupBy { NumberSelector.digits(it.number) }.values.map { same ->
                // Prefer a mobile row's formatting/label for the merged number.
                val rep = same.firstOrNull { MobileNumbers.isMobile(it.number, it.type, it.customLabel) }
                    ?: same.first()
                ContactNumber(
                    number = rep.number,
                    isMobile = same.any { MobileNumbers.isMobile(it.number, it.type, it.customLabel) },
                    isSuperPrimary = same.any { it.isSuperPrimary },
                    label = rep.typeLabel.ifBlank { same.firstNotNullOfOrNull { it.typeLabel.ifBlank { null } } ?: "" },
                )
            }
            val leaves = group.flatMap { it.realCopies }.flatMap { copy ->
                val accountKey = ContactFilter.accountKey(copy.accountName, copy.accountType)
                val knownGroups = copy.groupIds.filter { it in groupTitles }
                if (knownGroups.isEmpty()) {
                    listOf(ContactFilter.ungroupedKey(accountKey))
                } else {
                    knownGroups.map { ContactFilter.labelKey(accountKey, it) }
                }
            }.toSet()
            Person(
                id = contactIds.joinToString(","),
                contactId = contactIds.first(),
                displayName = displayName,
                aliases = aliases,
                numbers = numbers,
                sourceLeafKeys = leaves,
                shadowOnly = group.all { it.shadowOnly },
            )
        }.sortedBy { it.displayName }

        return ContactCatalog(
            persons = persons,
            accounts = accountTree(persons, copies, groupTitles),
            shadowOnlyCount = persons.count { it.shadowOnly },
        )
    }

    /** Real-account tree with distinct-person counts per account/label. */
    private fun accountTree(
        persons: List<Person>,
        copies: List<RawCopy>,
        groupTitles: Map<Long, String>,
    ): List<AccountSource> {
        val metaByAccountKey = LinkedHashMap<String, RawCopy>()
        for (copy in copies) {
            if (AccountKinds.isShadow(copy.accountType)) continue
            metaByAccountKey.putIfAbsent(
                ContactFilter.accountKey(copy.accountName, copy.accountType), copy,
            )
        }
        if (metaByAccountKey.isEmpty()) return emptyList()

        // leaf key -> (account key, title, isUngrouped, person ids)
        data class Leaf(val accountKey: String, val title: String, val isUngrouped: Boolean) {
            val personIds = HashSet<String>()
        }
        val leaves = LinkedHashMap<String, Leaf>()
        fun leafFor(key: String): Leaf? {
            leaves[key]?.let { return it }
            // Key shape: accountType \n accountName \n (#g<groupId> | #ungrouped)
            val parts = key.split("\n")
            if (parts.size < 3) return null
            val accountKey = parts[0] + "\n" + parts[1]
            if (accountKey !in metaByAccountKey) return null
            val marker = parts[2]
            val leaf = if (marker == ContactFilter.UNGROUPED_MARKER) {
                Leaf(accountKey, UNGROUPED_TITLE, isUngrouped = true)
            } else {
                val groupId = marker.removePrefix("#g").toLongOrNull() ?: return null
                Leaf(accountKey, groupTitles[groupId] ?: return null, isUngrouped = false)
            }
            leaves[key] = leaf
            return leaf
        }
        for (person in persons) {
            for (key in person.sourceLeafKeys) leafFor(key)?.personIds?.add(person.id)
        }

        return metaByAccountKey.entries.mapNotNull { (accountKey, meta) ->
            val accountLeaves = leaves.entries
                .filter { it.value.accountKey == accountKey && it.value.personIds.isNotEmpty() }
            if (accountLeaves.isEmpty()) return@mapNotNull null
            val labels = accountLeaves.map { (key, leaf) ->
                LabelSource(key, leaf.title, leaf.personIds.size, leaf.isUngrouped)
            }.sortedWith(compareBy<LabelSource> { it.isUngrouped }.thenBy { it.title })
            AccountSource(
                key = accountKey,
                title = ContactFilter.accountTitle(meta.accountName, meta.accountType),
                typeLabel = ContactFilter.typeLabel(meta.accountName, meta.accountType),
                isLocal = ContactFilter.isLocalAccount(meta.accountName, meta.accountType),
                contactCount = accountLeaves.flatMap { it.value.personIds }.toSet().size,
                labels = labels,
            )
        }.sortedWith(compareBy<AccountSource> { it.isLocal }.thenBy { it.title })
    }

    const val UNGROUPED_TITLE = "ללא תגית"
}
