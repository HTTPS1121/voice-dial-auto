package com.example.voicedialauto.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.GroupMembership
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import android.provider.ContactsContract.RawContacts
import androidx.core.content.ContextCompat

/**
 * Reads every contact that has a phone number from ContactsContract. Which numbers become dial
 * targets is decided by [NumberSelector] (default number > single mobile > every distinct number).
 * Also loads nickname / phonetic / given / family as match aliases (not shown in the UI), and the
 * account/label sources used by the settings filter (see [ContactFilter]).
 * Recent calls / favorites are intentionally NOT used.
 */
class ContactsRepository(private val context: Context) {

    /** Dialable entries (unfiltered) plus the account/label tree for the settings UI. */
    data class Loaded(val entries: List<ContactEntry>, val accounts: List<AccountSource>)

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /** Blocking; call off the main thread. Always uses the app context (safe from CarContext). */
    fun loadDialableContacts(): List<ContactEntry> = loadAll().entries

    /** Blocking; call off the main thread. */
    fun loadAll(): Loaded {
        if (!hasPermission()) return Loaded(emptyList(), emptyList())
        val app = context.applicationContext
        val projection = arrayOf(
            Phone.CONTACT_ID,
            Phone.DISPLAY_NAME_PRIMARY,
            Phone.NUMBER,
            Phone.TYPE,
            Phone.LABEL,
            Phone.IS_SUPER_PRIMARY,
        )
        data class Row(val id: Long, val name: String, val number: String, val type: Int, val label: String?, val superPrimary: Boolean)

        val rows = ArrayList<Row>()
        app.contentResolver.query(Phone.CONTENT_URI, projection, null, null, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(Phone.CONTACT_ID)
            val iName = c.getColumnIndexOrThrow(Phone.DISPLAY_NAME_PRIMARY)
            val iNum = c.getColumnIndexOrThrow(Phone.NUMBER)
            val iType = c.getColumnIndexOrThrow(Phone.TYPE)
            val iLabel = c.getColumnIndexOrThrow(Phone.LABEL)
            val iSp = c.getColumnIndexOrThrow(Phone.IS_SUPER_PRIMARY)
            while (c.moveToNext()) {
                val name = c.getString(iName) ?: continue
                val number = c.getString(iNum) ?: continue
                if (number.isBlank()) continue
                rows += Row(c.getLong(iId), name, number, c.getInt(iType), c.getString(iLabel), c.getInt(iSp) != 0)
            }
        }
        if (rows.isEmpty()) return Loaded(emptyList(), emptyList())

        val contactIds = rows.map { it.id }.toSet()
        val aliasesById = runCatching { loadAliases(app, contactIds) }
            .onFailure { android.util.Log.w("ContactsRepository", "aliases failed", it) }
            .getOrDefault(emptyMap())
        // Sources are best-effort: if they fail, entries carry no leaves and fail open
        // (everything shown), which is the pre-filter behavior.
        val sources = runCatching { loadSources(app, contactIds) }
            .onFailure { android.util.Log.w("ContactsRepository", "sources failed", it) }
            .getOrDefault(Sources(emptyMap(), emptyList()))

        // v15: account copies ("… Me", "meapi - …") collapse to one clean entry per number.
        val entries = ContactDedupe.dedupe(rows.groupBy { it.id }.flatMap { (id, list) ->
            val byNumber = list.associateBy { it.number }
            val aliases = aliasesById[id].orEmpty()
            val leaves = sources.leavesByContactId[id].orEmpty()
            NumberSelector.select(list.map { PhoneRow(it.number, it.type == Phone.TYPE_MOBILE, it.superPrimary) })
                .map { sel ->
                    val r = byNumber.getValue(sel.number)
                    val label = Phone.getTypeLabel(app.resources, r.type, r.label).toString()
                    ContactEntry(r.id, r.name, r.number, label, aliases, leaves)
                }
        })
        return Loaded(entries, sources.accounts)
    }

    private data class Sources(
        val leavesByContactId: Map<Long, Set<String>>,
        val accounts: List<AccountSource>,
    )

    private data class RawInfo(val contactId: Long, val accountName: String?, val accountType: String?)
    private data class GroupInfo(val id: Long, val title: String)

    /**
     * Account/label membership for the dialable contacts:
     * RawContacts gives each contact copy its account (null name+type = local on device);
     * Groups + GroupMembership give the labels. A copy with no label in its account falls
     * under that account's "ungrouped" leaf. Counts are distinct dialable contacts.
     */
    private fun loadSources(app: Context, contactIds: Set<Long>): Sources {
        val rawById = HashMap<Long, RawInfo>()
        app.contentResolver.query(
            RawContacts.CONTENT_URI,
            arrayOf(
                RawContacts._ID, RawContacts.CONTACT_ID,
                RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE, RawContacts.DELETED,
            ),
            null, null, null,
        )?.use { c ->
            val iRaw = c.getColumnIndexOrThrow(RawContacts._ID)
            val iContact = c.getColumnIndexOrThrow(RawContacts.CONTACT_ID)
            val iName = c.getColumnIndex(RawContacts.ACCOUNT_NAME)
            val iType = c.getColumnIndex(RawContacts.ACCOUNT_TYPE)
            val iDeleted = c.getColumnIndex(RawContacts.DELETED)
            while (c.moveToNext()) {
                if (iDeleted >= 0 && c.getInt(iDeleted) != 0) continue
                val contactId = c.getLong(iContact)
                if (contactId !in contactIds) continue
                rawById[c.getLong(iRaw)] = RawInfo(
                    contactId,
                    if (iName >= 0) c.getString(iName) else null,
                    if (iType >= 0) c.getString(iType) else null,
                )
            }
        }
        if (rawById.isEmpty()) return Sources(emptyMap(), emptyList())

        val groupsById = HashMap<Long, GroupInfo>()
        app.contentResolver.query(
            Groups.CONTENT_URI,
            arrayOf(Groups._ID, Groups.TITLE, Groups.SYSTEM_ID, Groups.DELETED),
            null, null, null,
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(Groups._ID)
            val iTitle = c.getColumnIndex(Groups.TITLE)
            val iSystem = c.getColumnIndex(Groups.SYSTEM_ID)
            val iDeleted = c.getColumnIndex(Groups.DELETED)
            while (c.moveToNext()) {
                if (iDeleted >= 0 && c.getInt(iDeleted) != 0) continue
                val title = (if (iTitle >= 0) c.getString(iTitle) else null)?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: (if (iSystem >= 0) c.getString(iSystem) else null)?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    ?: continue
                val id = c.getLong(iId)
                groupsById[id] = GroupInfo(id, title)
            }
        }

        // rawId -> groupIds
        val groupsByRaw = HashMap<Long, MutableSet<Long>>()
        app.contentResolver.query(
            Data.CONTENT_URI,
            arrayOf(Data.RAW_CONTACT_ID, GroupMembership.GROUP_ROW_ID),
            "${Data.MIMETYPE}=?",
            arrayOf(GroupMembership.CONTENT_ITEM_TYPE),
            null,
        )?.use { c ->
            val iRaw = c.getColumnIndexOrThrow(Data.RAW_CONTACT_ID)
            val iGroup = c.getColumnIndexOrThrow(GroupMembership.GROUP_ROW_ID)
            while (c.moveToNext()) {
                val rawId = c.getLong(iRaw)
                if (rawId !in rawById) continue
                val groupId = c.getLong(iGroup)
                if (groupId !in groupsById) continue
                groupsByRaw.getOrPut(rawId) { HashSet() } += groupId
            }
        }

        val leavesByContact = HashMap<Long, MutableSet<String>>()
        val accountMeta = LinkedHashMap<String, Pair<String?, String?>>()
        val accountContacts = HashMap<String, MutableSet<Long>>()
        val labelTitle = HashMap<String, String>()
        val labelContacts = HashMap<String, MutableSet<Long>>()
        val labelAccount = HashMap<String, String>()

        for ((rawId, raw) in rawById) {
            val accountKey = ContactFilter.accountKey(raw.accountName, raw.accountType)
            accountMeta.putIfAbsent(accountKey, raw.accountName to raw.accountType)
            accountContacts.getOrPut(accountKey) { HashSet() } += raw.contactId
            val groupIds = groupsByRaw[rawId].orEmpty()
            val leaves = leavesByContact.getOrPut(raw.contactId) { HashSet() }
            if (groupIds.isEmpty()) {
                val key = ContactFilter.ungroupedKey(accountKey)
                leaves += key
                labelTitle.putIfAbsent(key, UNGROUPED_TITLE)
                labelAccount.putIfAbsent(key, accountKey)
                labelContacts.getOrPut(key) { HashSet() } += raw.contactId
            } else {
                for (groupId in groupIds) {
                    val group = groupsById.getValue(groupId)
                    // The label belongs to the account of the raw copy carrying it.
                    val key = ContactFilter.labelKey(accountKey, groupId)
                    leaves += key
                    labelTitle.putIfAbsent(key, group.title)
                    labelAccount.putIfAbsent(key, accountKey)
                    labelContacts.getOrPut(key) { HashSet() } += raw.contactId
                }
            }
        }

        val accounts = accountMeta.entries.map { (accountKey, meta) ->
            val (name, type) = meta
            val labels = labelContacts.entries
                .filter { labelAccount[it.key] == accountKey && it.value.isNotEmpty() }
                .map { (key, contacts) ->
                    LabelSource(
                        key = key,
                        title = labelTitle[key] ?: UNGROUPED_TITLE,
                        contactCount = contacts.size,
                        isUngrouped = key.endsWith(ContactFilter.UNGROUPED_MARKER),
                    )
                }
                .sortedWith(compareBy<LabelSource> { it.isUngrouped }.thenBy { it.title })
            AccountSource(
                key = accountKey,
                title = ContactFilter.accountTitle(name, type),
                typeLabel = ContactFilter.typeLabel(name, type),
                isLocal = ContactFilter.isLocalAccount(name, type),
                contactCount = accountContacts[accountKey]?.size ?: 0,
                labels = labels,
            )
        }.filter { it.contactCount > 0 }
            .sortedWith(compareBy<AccountSource> { it.isLocal }.thenBy { it.title })

        return Sources(leavesByContact, accounts)
    }

    /** Nicknames, phonetic names, given/family — keyed by contact id. */
    private fun loadAliases(app: Context, ids: Set<Long>): Map<Long, List<String>> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<Long, MutableList<String>>()
        fun add(id: Long, value: String?) {
            val v = value?.trim().orEmpty()
            if (v.isNotEmpty()) out.getOrPut(id) { ArrayList() }.add(v)
        }

        // v11: Contacts.PHONETIC_NAME is derived from StructuredName's phonetic parts (read below),
        // so the extra full scan of the Contacts table was dropped. Aliases = ONE Data query in total.
        // Nickname + StructuredName given/family/phonetic parts.
        val sel = "${Data.MIMETYPE}=? OR ${Data.MIMETYPE}=?"
        val args = arrayOf(Nickname.CONTENT_ITEM_TYPE, StructuredName.CONTENT_ITEM_TYPE)
        app.contentResolver.query(
            Data.CONTENT_URI,
            arrayOf(
                Data.CONTACT_ID, Data.MIMETYPE,
                Nickname.NAME,
                StructuredName.GIVEN_NAME, StructuredName.FAMILY_NAME,
                StructuredName.PHONETIC_GIVEN_NAME, StructuredName.PHONETIC_FAMILY_NAME,
            ),
            sel, args, null,
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(Data.CONTACT_ID)
            val iMime = c.getColumnIndexOrThrow(Data.MIMETYPE)
            val iNick = c.getColumnIndex(Nickname.NAME)
            val iGiven = c.getColumnIndex(StructuredName.GIVEN_NAME)
            val iFamily = c.getColumnIndex(StructuredName.FAMILY_NAME)
            val iPGiven = c.getColumnIndex(StructuredName.PHONETIC_GIVEN_NAME)
            val iPFamily = c.getColumnIndex(StructuredName.PHONETIC_FAMILY_NAME)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                if (id !in ids) continue
                when (c.getString(iMime)) {
                    Nickname.CONTENT_ITEM_TYPE -> if (iNick >= 0) add(id, c.getString(iNick))
                    StructuredName.CONTENT_ITEM_TYPE -> {
                        if (iGiven >= 0) add(id, c.getString(iGiven))
                        if (iFamily >= 0) add(id, c.getString(iFamily))
                        if (iPGiven >= 0) add(id, c.getString(iPGiven))
                        if (iPFamily >= 0) add(id, c.getString(iPFamily))
                    }
                }
            }
        }
        return out.mapValues { (_, list) -> list.distinct() }
    }

    companion object {
        const val UNGROUPED_TITLE = "ללא תגית"
    }
}
