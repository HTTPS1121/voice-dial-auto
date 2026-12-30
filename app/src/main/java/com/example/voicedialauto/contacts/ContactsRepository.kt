package com.example.voicedialauto.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.GroupMembership
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import android.provider.ContactsContract.RawContacts
import androidx.core.content.ContextCompat

/**
 * Fetches contact rows from ContactsContract and hands them to [ContactCatalogBuilder],
 * which owns the model (identity, real vs shadow accounts, sources, numbers — SPEC §6a).
 * This class makes no filtering decisions. Recent calls / favorites are not used.
 */
class ContactsRepository(private val context: Context) {

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /** Blocking; call off the main thread. Always uses the app context (safe from CarContext). */
    fun loadCatalog(): ContactCatalog {
        if (!hasPermission()) return ContactCatalog.EMPTY
        val app = context.applicationContext
        val phones = loadPhones(app)
        // People with no number at all are part of the model (shown/counted; the
        // has-phone-only switch hides them). Best-effort like copies/groups.
        val phoneless = runCatching { loadPhoneless(app) }
            .onFailure { android.util.Log.w(TAG, "phoneless failed", it) }
            .getOrDefault(emptyList())
        if (phones.isEmpty() && phoneless.isEmpty()) return ContactCatalog.EMPTY
        val contactIds = phones.map { it.contactId }.toSet() + phoneless.map { it.contactId }

        val aliases = runCatching { loadAliases(app, contactIds) }
            .onFailure { android.util.Log.w(TAG, "aliases failed", it) }
            .getOrDefault(emptyMap())
        // Copies/groups are best-effort: if they fail, people carry no sources and
        // fail open (everything shown), which is the pre-filter behavior.
        val copies = runCatching { loadCopies(app, contactIds) }
            .onFailure { android.util.Log.w(TAG, "copies failed", it) }
            .getOrDefault(emptyList())
        val groupTitles = runCatching { loadGroupTitles(app) }
            .onFailure { android.util.Log.w(TAG, "groups failed", it) }
            .getOrDefault(emptyMap())

        return ContactCatalogBuilder.build(phones, copies, groupTitles, aliases, phoneless)
    }

    private fun loadPhones(app: Context): List<RawPhone> {
        // RAW_CONTACT_ID attributes each number to its account copy, so shadow copies
        // can be ignored exactly. If a provider rejects the column, retry without it
        // (attribution then falls back to the aggregated contactId).
        return runCatching { queryPhones(app, withRawId = true) }
            .onFailure { android.util.Log.w(TAG, "phones with raw id failed, retrying", it) }
            .getOrElse { queryPhones(app, withRawId = false) }
    }

    private fun queryPhones(app: Context, withRawId: Boolean): List<RawPhone> {
        val projection = mutableListOf(
            Phone.CONTACT_ID,
            Phone.DISPLAY_NAME_PRIMARY,
            Phone.NUMBER,
            Phone.TYPE,
            Phone.LABEL,
            Phone.IS_SUPER_PRIMARY,
        )
        if (withRawId) projection += Data.RAW_CONTACT_ID
        val rows = ArrayList<RawPhone>()
        app.contentResolver.query(Phone.CONTENT_URI, projection.toTypedArray(), null, null, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(Phone.CONTACT_ID)
            val iName = c.getColumnIndexOrThrow(Phone.DISPLAY_NAME_PRIMARY)
            val iNum = c.getColumnIndexOrThrow(Phone.NUMBER)
            val iType = c.getColumnIndexOrThrow(Phone.TYPE)
            val iLabel = c.getColumnIndexOrThrow(Phone.LABEL)
            val iSp = c.getColumnIndexOrThrow(Phone.IS_SUPER_PRIMARY)
            val iRaw = if (withRawId) c.getColumnIndex(Data.RAW_CONTACT_ID) else -1
            while (c.moveToNext()) {
                val name = c.getString(iName) ?: continue
                val number = c.getString(iNum) ?: continue
                if (number.isBlank()) continue
                val type = if (c.isNull(iType)) null else c.getInt(iType)
                val customLabel = c.getString(iLabel)
                rows += RawPhone(
                    contactId = c.getLong(iId),
                    rawId = if (iRaw >= 0 && !c.isNull(iRaw)) c.getLong(iRaw) else null,
                    name = name,
                    number = number,
                    type = type,
                    typeLabel = Phone.getTypeLabel(
                        app.resources, type ?: Phone.TYPE_OTHER, customLabel,
                    ).toString(),
                    customLabel = customLabel,
                    isSuperPrimary = c.getInt(iSp) != 0,
                )
            }
        }
        return rows
    }

    /** Aggregated contacts with no phone number (HAS_PHONE_NUMBER = 0). */
    private fun loadPhoneless(app: Context): List<PhonelessContact> {
        val rows = ArrayList<PhonelessContact>()
        app.contentResolver.query(
            Contacts.CONTENT_URI,
            arrayOf(Contacts._ID, Contacts.DISPLAY_NAME_PRIMARY),
            "${Contacts.HAS_PHONE_NUMBER}=0",
            null, null,
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(Contacts._ID)
            val iName = c.getColumnIndex(Contacts.DISPLAY_NAME_PRIMARY)
            while (c.moveToNext()) {
                val name = (if (iName >= 0) c.getString(iName) else null)?.trim().orEmpty()
                if (name.isEmpty()) continue
                rows += PhonelessContact(c.getLong(iId), name)
            }
        }
        return rows
    }

    /** RawContact copies (account per copy) with their group memberships. */
    private fun loadCopies(app: Context, contactIds: Set<Long>): List<RawCopy> {
        data class CopyRow(val rawId: Long, val contactId: Long, val name: String?, val type: String?)
        val rows = ArrayList<CopyRow>()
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
                rows += CopyRow(
                    c.getLong(iRaw), contactId,
                    if (iName >= 0) c.getString(iName) else null,
                    if (iType >= 0) c.getString(iType) else null,
                )
            }
        }
        if (rows.isEmpty()) return emptyList()

        val rawIds = rows.map { it.rawId }.toSet()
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
                if (rawId !in rawIds) continue
                groupsByRaw.getOrPut(rawId) { HashSet() } += c.getLong(iGroup)
            }
        }
        return rows.map { RawCopy(it.rawId, it.contactId, it.name, it.type, groupsByRaw[it.rawId].orEmpty()) }
    }

    private fun loadGroupTitles(app: Context): Map<Long, String> {
        val titles = HashMap<Long, String>()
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
                titles[c.getLong(iId)] = title
            }
        }
        return titles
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
        private const val TAG = "ContactsRepository"
    }
}
