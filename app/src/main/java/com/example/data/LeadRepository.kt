package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

class LeadRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Please sign in with Google before accessing leads.")
    }

    fun observeLeads(userId: String): Flow<List<Lead>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank." }
        val path = "users/$userId/leads"
        emitAll(
            db.collection("users").document(userId).collection("leads")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(Lead::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending {
                            it.updatedAt ?: it.createdAt ?: Timestamp(0, 0)
                        }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw (firestoreError ?: error)
                }
        )
    }

    suspend fun addLead(draft: LeadDraft): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/leads"
        return try {
            val uid = requireUserId()
            val cleanName = draft.name.trim().take(LeadBounds.MAX_NAME)
            require(cleanName.isNotEmpty()) { "Business name is required." }

            val docRef = db.collection("users").document(uid).collection("leads").document()
            docPath = docRef.path

            val payload = buildCreatePayload(uid, draft.copy(name = cleanName))
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateLead(leadId: String, draft: LeadDraft): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/leads/$leadId"
        return try {
            val uid = requireUserId()
            require(leadId.isNotBlank()) { "Lead ID must not be blank." }
            val cleanName = draft.name.trim().take(LeadBounds.MAX_NAME)
            require(cleanName.isNotEmpty()) { "Business name is required." }

            val docRef = db.collection("users").document(uid).collection("leads").document(leadId)
            docPath = docRef.path

            val updatePayload = mapOf(
                "name" to cleanName,
                "phone" to draft.phone.trim().take(LeadBounds.MAX_PHONE),
                "address" to draft.address.trim().take(LeadBounds.MAX_ADDRESS),
                "contact" to draft.contact.trim().take(LeadBounds.MAX_CONTACT),
                "email" to draft.email.trim().take(LeadBounds.MAX_EMAIL),
                "serviceOffered" to draft.serviceOffered.trim().take(LeadBounds.MAX_SERVICE),
                "status" to draft.status.wireValue,
                "followup" to draft.followup.trim().take(LeadBounds.MAX_FOLLOWUP),
                "notes" to draft.notes.trim().take(LeadBounds.MAX_NOTES),
                "website" to draft.website.trim().take(LeadBounds.MAX_WEBSITE),
                "source" to draft.source.trim().ifEmpty { "manual" }.take(LeadBounds.MAX_SOURCE),
                "rating" to draft.rating.trim().take(LeadBounds.MAX_RATING),
                "aiPitch" to draft.aiPitch.trim().take(LeadBounds.MAX_AI_PITCH),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.update(updatePayload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateStatus(leadId: String, status: LeadStatus): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/leads/$leadId"
        return try {
            val uid = requireUserId()
            require(leadId.isNotBlank()) { "Lead ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("leads").document(leadId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "status" to status.wireValue,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveAiPitch(leadId: String, aiPitch: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/leads/$leadId"
        return try {
            val uid = requireUserId()
            require(leadId.isNotBlank()) { "Lead ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("leads").document(leadId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "aiPitch" to aiPitch.trim().take(LeadBounds.MAX_AI_PITCH),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteLead(leadId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/leads/$leadId"
        return try {
            val uid = requireUserId()
            require(leadId.isNotBlank()) { "Lead ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("leads").document(leadId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun importScrapedPlaces(places: List<ScrapedPlace>, defaultService: String): Result<Int> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/leads"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("leads")
            path = colRef.path
            val validPlaces = places.filter { it.name.isNotBlank() }
            if (validPlaces.isEmpty()) return Result.success(0)

            // Firestore batches support up to 500 writes
            validPlaces.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { place ->
                    val docRef = colRef.document()
                    val draft = LeadDraft(
                        name = place.name,
                        phone = place.phone,
                        contact = place.contact,
                        email = place.email,
                        address = place.address,
                        serviceOffered = defaultService.ifBlank { place.serviceOffered }.ifBlank { place.category },
                        status = LeadStatus.NEW,
                        website = place.website,
                        rating = place.rating,
                        source = "gmap_scraper",
                        notes = buildString {
                            if (place.category.isNotBlank()) append("Category: ${place.category}")
                            if (place.rating.isNotBlank()) {
                                if (isNotEmpty()) append("\n")
                                append("Google Rating: ${place.rating}")
                            }
                            if (place.hours.isNotBlank()) {
                                if (isNotEmpty()) append("\n")
                                append("Hours: ${place.hours}")
                            }
                            if (place.website.isNotBlank()) {
                                if (isNotEmpty()) append("\n")
                                append("Website: ${place.website}")
                            }
                            if (place.mapsUrl.isNotBlank()) {
                                if (isNotEmpty()) append("\n")
                                append("Maps: ${place.mapsUrl}")
                            }
                        }
                    )
                    batch.set(docRef, buildCreatePayload(uid, draft))
                }
                batch.commit().await()
            }
            Result.success(validPlaces.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun importBackupJson(jsonText: String): Result<Int> {
        var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/leads"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid).collection("leads")
            path = colRef.path
            val array = JSONArray(jsonText.trim())
            val drafts = mutableListOf<LeadDraft>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                if (name.isBlank()) continue
                val serviceVal = obj.optString("serviceOffered", "").ifBlank {
                    obj.optString("service", "")
                }
                drafts.add(
                    LeadDraft(
                        name = name,
                        phone = obj.optString("phone", ""),
                        address = obj.optString("address", ""),
                        contact = obj.optString("contact", ""),
                        email = obj.optString("email", ""),
                        serviceOffered = serviceVal,
                        status = LeadStatus.fromWireValue(obj.optString("status", "new")),
                        followup = obj.optString("followup", ""),
                        notes = obj.optString("notes", ""),
                        website = obj.optString("website", ""),
                        rating = obj.optString("rating", ""),
                        aiPitch = obj.optString("aiPitch", ""),
                        source = obj.optString("source", "backup_import").ifBlank { "backup_import" },
                    )
                )
            }
            require(drafts.isNotEmpty()) { "No valid leads found in the backup JSON." }
            drafts.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { draft ->
                    val docRef = colRef.document()
                    batch.set(docRef, buildCreatePayload(uid, draft))
                }
                batch.commit().await()
            }
            Result.success(drafts.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun exportLeadsJson(leads: List<Lead>): String {
        val arr = JSONArray()
        leads.forEach { lead ->
            arr.put(
                JSONObject().apply {
                    put("name", lead.name)
                    put("phone", lead.phone)
                    put("address", lead.address)
                    put("contact", lead.contact)
                    put("email", lead.email)
                    put("service", lead.serviceOffered)
                    put("serviceOffered", lead.serviceOffered)
                    put("status", lead.status)
                    put("followup", lead.followup)
                    put("notes", lead.notes)
                    put("website", lead.website)
                    put("rating", lead.rating)
                    put("source", lead.source)
                    put("aiPitch", lead.aiPitch)
                }
            )
        }
        return arr.toString(2)
    }

    private fun buildCreatePayload(uid: String, draft: LeadDraft): Map<String, Any> {
        return mapOf(
            "userId" to uid,
            "name" to draft.name.trim().take(LeadBounds.MAX_NAME),
            "phone" to draft.phone.trim().take(LeadBounds.MAX_PHONE),
            "address" to draft.address.trim().take(LeadBounds.MAX_ADDRESS),
            "contact" to draft.contact.trim().take(LeadBounds.MAX_CONTACT),
            "email" to draft.email.trim().take(LeadBounds.MAX_EMAIL),
            "serviceOffered" to draft.serviceOffered.trim().take(LeadBounds.MAX_SERVICE),
            "status" to draft.status.wireValue,
            "followup" to draft.followup.trim().take(LeadBounds.MAX_FOLLOWUP),
            "notes" to draft.notes.trim().take(LeadBounds.MAX_NOTES),
            "website" to draft.website.trim().take(LeadBounds.MAX_WEBSITE),
            "source" to draft.source.trim().ifEmpty { "manual" }.take(LeadBounds.MAX_SOURCE),
            "rating" to draft.rating.trim().take(LeadBounds.MAX_RATING),
            "aiPitch" to draft.aiPitch.trim().take(LeadBounds.MAX_AI_PITCH),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )
    }
}
