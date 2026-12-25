package com.example.contacts

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.LeadDraft
import com.example.data.ScrapedPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "ContactsSyncHelper"
private const val PREFS_NAME = "freelance_crm_prefs"
private const val KEY_AUTO_SAVE_GMAIL = "auto_save_gmail_contacts"

val REQUIRED_CONTACTS_PERMISSIONS = arrayOf(
    Manifest.permission.READ_CONTACTS,
    Manifest.permission.WRITE_CONTACTS,
)

data class ContactPayload(
    val businessName: String,
    val phone: String,
    val email: String,
    val address: String,
    val website: String,
    val serviceOffered: String,
    val contactPerson: String,
    val notes: String,
)

sealed interface ContactSaveResult {
    data class Saved(val businessName: String, val accountLabel: String) : ContactSaveResult
    data class Duplicate(val businessName: String) : ContactSaveResult
    data class MissingDetails(val reason: String) : ContactSaveResult
    data class PermissionRequired(val reason: String) : ContactSaveResult
    data class Error(val message: String) : ContactSaveResult
}

data class BatchContactSyncResult(
    val savedCount: Int,
    val duplicateCount: Int,
    val skippedNoInfoCount: Int,
    val failedCount: Int,
    val accountLabel: String,
)

fun isAutoSaveGmailEnabled(context: Context): Boolean {
    return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getBoolean(KEY_AUTO_SAVE_GMAIL, true)
}

fun setAutoSaveGmailEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(KEY_AUTO_SAVE_GMAIL, enabled)
        .apply()
}

fun hasContactsPermission(context: Context): Boolean {
    return REQUIRED_CONTACTS_PERMISSIONS.all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }
}

fun buildContactPayload(
    businessName: String,
    phone: String = "",
    email: String = "",
    address: String = "",
    website: String = "",
    serviceOffered: String = "",
    contactPerson: String = "",
    notes: String = "",
): ContactPayload? {
    val cleanName = businessName.trim()
    if (cleanName.isBlank()) return null

    val cleanPhone = phone.trim()
    val cleanEmail = email.trim()
    val combinedNote = buildString {
        if (contactPerson.isNotBlank() && !contactPerson.equals(cleanName, ignoreCase = true)) {
            append("Contact person: ${contactPerson.trim()}")
        }
        if (serviceOffered.isNotBlank()) {
            if (isNotEmpty()) append("\n")
            append("Service: ${serviceOffered.trim()}")
        }
        if (notes.isNotBlank()) {
            if (isNotEmpty()) append("\n")
            append(notes.trim())
        }
    }

    return ContactPayload(
        businessName = cleanName,
        phone = cleanPhone,
        email = cleanEmail,
        address = address.trim(),
        website = website.trim(),
        serviceOffered = serviceOffered.trim(),
        contactPerson = contactPerson.trim(),
        notes = combinedNote,
    )
}

fun payloadFromDraft(draft: LeadDraft): ContactPayload? = buildContactPayload(
    businessName = draft.name,
    phone = draft.phone,
    email = draft.email,
    address = draft.address,
    website = draft.website,
    serviceOffered = draft.serviceOffered,
    contactPerson = draft.contact,
    notes = draft.notes,
)

fun payloadFromScrapedPlace(place: ScrapedPlace, defaultService: String = ""): ContactPayload? =
    buildContactPayload(
        businessName = place.name,
        phone = place.phone,
        email = place.email,
        address = place.address,
        website = place.website,
        serviceOffered = defaultService.ifBlank { place.serviceOffered }.ifBlank { place.category },
        contactPerson = place.contact,
        notes = listOfNotNull(
            place.rating.takeIf { it.isNotBlank() }?.let { "Rating: $it" },
            place.hours.takeIf { it.isNotBlank() }?.let { "Hours: $it" },
        ).joinToString("\n"),
    )

/**
 * Finds the target Gmail (`com.google`) account on the Android device so ContactsContract syncs
 * saved business leads straight into Google Contacts.
 */
fun resolveGoogleContactsAccount(context: Context, preferredEmail: String): Pair<String, String>? {
    val cleanPreferred = preferredEmail.trim()
    val googleAccounts = LinkedHashSet<String>()

    runCatching {
        context.contentResolver.query(
            ContactsContract.Settings.CONTENT_URI,
            arrayOf(ContactsContract.Settings.ACCOUNT_NAME, ContactsContract.Settings.ACCOUNT_TYPE),
            "${ContactsContract.Settings.ACCOUNT_TYPE} = ?",
            arrayOf("com.google"),
            null,
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.Settings.ACCOUNT_NAME)
            while (cursor.moveToNext()) {
                val accName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                if (accName.isNotBlank()) googleAccounts.add(accName)
            }
        }
    }

    if (googleAccounts.isEmpty()) {
        runCatching {
            context.contentResolver.query(
                ContactsContract.RawContacts.CONTENT_URI,
                arrayOf(ContactsContract.RawContacts.ACCOUNT_NAME),
                "${ContactsContract.RawContacts.ACCOUNT_TYPE} = ?",
                arrayOf("com.google"),
                null,
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
                while (cursor.moveToNext()) {
                    val accName = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    if (accName.isNotBlank()) googleAccounts.add(accName)
                }
            }
        }
    }

    val matchedPreferred = googleAccounts.firstOrNull { it.equals(cleanPreferred, ignoreCase = true) }
    val selectedName = matchedPreferred ?: googleAccounts.firstOrNull()
    return if (!selectedName.isNullOrBlank()) {
        selectedName to "com.google"
    } else {
        null
    }
}

private fun isDuplicateBusinessContact(context: Context, payload: ContactPayload): Boolean {
    return try {
        val resolver = context.contentResolver

        // 1. Check exact business display name (case-insensitive)
        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID),
            "${ContactsContract.Data.MIMETYPE} = ? AND LOWER(${ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME}) = ?",
            arrayOf(
                ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                payload.businessName.lowercase(),
            ),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) return true
        }

        // 2. Check normalized phone suffix (last 7+ digits)
        val cleanDigits = payload.phone.filter(Char::isDigit)
        if (cleanDigits.length >= 7) {
            val suffix = cleanDigits.takeLast(7)
            resolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                null,
                null,
                null,
            )?.use { cursor ->
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val existing = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                    val existingDigits = existing.filter(Char::isDigit)
                    if (existingDigits.length >= 7 && existingDigits.endsWith(suffix)) {
                        return true
                    }
                }
            }
        }
        false
    } catch (e: Exception) {
        Log.w(TAG, "Duplicate check skipped: ${e.message}")
        false
    }
}

suspend fun saveContactToGmailByBusinessName(
    context: Context,
    payload: ContactPayload,
    preferredGmail: String,
): ContactSaveResult = withContext(Dispatchers.IO) {
    if (!hasContactsPermission(context)) {
        return@withContext ContactSaveResult.PermissionRequired(
            "Allow Contacts permission to auto-save contacts to Gmail."
        )
    }
    if (payload.phone.isBlank() && payload.email.isBlank()) {
        return@withContext ContactSaveResult.MissingDetails(
            "No phone number or email to save for ${payload.businessName}."
        )
    }

    if (isDuplicateBusinessContact(context, payload)) {
        return@withContext ContactSaveResult.Duplicate(payload.businessName)
    }

    val resolvedAccount = resolveGoogleContactsAccount(context, preferredGmail)
    val accountLabel = resolvedAccount?.first ?: "Device Contacts"

    try {
        val ops = ArrayList<ContentProviderOperation>()
        val rawContactInsertIndex = 0

        ops.add(
            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .apply {
                    if (resolvedAccount != null) {
                        withValue(ContactsContract.RawContacts.ACCOUNT_NAME, resolvedAccount.first)
                        withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, resolvedAccount.second)
                    } else {
                        withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                        withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    }
                }
                .build()
        )

        // Primary contact name = Business Name
        ops.add(
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                )
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, payload.businessName)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, payload.businessName)
                .build()
        )

        // Company & role/service offered
        ops.add(
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
                )
                .withValue(ContactsContract.CommonDataKinds.Organization.COMPANY, payload.businessName)
                .withValue(ContactsContract.CommonDataKinds.Organization.TITLE, payload.serviceOffered)
                .withValue(
                    ContactsContract.CommonDataKinds.Organization.TYPE,
                    ContactsContract.CommonDataKinds.Organization.TYPE_WORK,
                )
                .build()
        )

        if (payload.phone.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, payload.phone)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_WORK,
                    )
                    .build()
            )
        }

        if (payload.email.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                    )
                    .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, payload.email)
                    .withValue(
                        ContactsContract.CommonDataKinds.Email.TYPE,
                        ContactsContract.CommonDataKinds.Email.TYPE_WORK,
                    )
                    .build()
            )
        }

        if (payload.address.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE,
                    )
                    .withValue(ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS, payload.address)
                    .withValue(
                        ContactsContract.CommonDataKinds.StructuredPostal.TYPE,
                        ContactsContract.CommonDataKinds.StructuredPostal.TYPE_WORK,
                    )
                    .build()
            )
        }

        if (payload.website.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE,
                    )
                    .withValue(ContactsContract.CommonDataKinds.Website.URL, payload.website)
                    .withValue(
                        ContactsContract.CommonDataKinds.Website.TYPE,
                        ContactsContract.CommonDataKinds.Website.TYPE_WORK,
                    )
                    .build()
            )
        }

        if (payload.notes.isNotBlank()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE,
                    )
                    .withValue(ContactsContract.CommonDataKinds.Note.NOTE, payload.notes)
                    .build()
            )
        }

        context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        ContactSaveResult.Saved(businessName = payload.businessName, accountLabel = accountLabel)
    } catch (e: Exception) {
        Log.e(TAG, "Failed saving contact ${payload.businessName}", e)
        ContactSaveResult.Error(e.localizedMessage ?: "Failed to save contact.")
    }
}

suspend fun savePayloadsToGmailContacts(
    context: Context,
    payloads: List<ContactPayload>,
    preferredGmail: String,
): BatchContactSyncResult {
    var saved = 0
    var duplicates = 0
    var skippedNoInfo = 0
    var failed = 0
    var label = preferredGmail.ifBlank { "Google Contacts" }

    for (payload in payloads) {
        when (val res = saveContactToGmailByBusinessName(context, payload, preferredGmail)) {
            is ContactSaveResult.Saved -> {
                saved++
                label = res.accountLabel
            }
            is ContactSaveResult.Duplicate -> duplicates++
            is ContactSaveResult.MissingDetails -> skippedNoInfo++
            is ContactSaveResult.PermissionRequired -> {
                failed++
                break
            }
            is ContactSaveResult.Error -> failed++
        }
    }

    return BatchContactSyncResult(
        savedCount = saved,
        duplicateCount = duplicates,
        skippedNoInfoCount = skippedNoInfo,
        failedCount = failed,
        accountLabel = label,
    )
}

/**
 * Zero-permission fallback that opens Android's Contacts "New Contact" screen pre-filled by Business Name.
 */
fun openInsertContactIntent(context: Context, payload: ContactPayload): Boolean {
    val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
        type = ContactsContract.RawContacts.CONTENT_TYPE
        putExtra(ContactsContract.Intents.Insert.NAME, payload.businessName)
        putExtra(ContactsContract.Intents.Insert.COMPANY, payload.businessName)
        if (payload.phone.isNotBlank()) {
            putExtra(ContactsContract.Intents.Insert.PHONE, payload.phone)
            putExtra(
                ContactsContract.Intents.Insert.PHONE_TYPE,
                ContactsContract.CommonDataKinds.Phone.TYPE_WORK,
            )
        }
        if (payload.email.isNotBlank()) {
            putExtra(ContactsContract.Intents.Insert.EMAIL, payload.email)
            putExtra(
                ContactsContract.Intents.Insert.EMAIL_TYPE,
                ContactsContract.CommonDataKinds.Email.TYPE_WORK,
            )
        }
        if (payload.address.isNotBlank()) {
            putExtra(ContactsContract.Intents.Insert.POSTAL, payload.address)
        }
        if (payload.serviceOffered.isNotBlank()) {
            putExtra(ContactsContract.Intents.Insert.JOB_TITLE, payload.serviceOffered)
        }
        if (payload.notes.isNotBlank()) {
            putExtra(ContactsContract.Intents.Insert.NOTES, payload.notes)
        }
    }
    return safeStartActivity(context, intent, "No Contacts app available on this device.")
}
