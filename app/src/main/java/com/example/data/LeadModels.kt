package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class LeadStatus(val wireValue: String, val label: String) {
    NEW("new", "New lead"),
    APPROACHED("approached", "Approached"),
    NO_REPLY("noreply", "Not responding"),
    REJECTED("rejected", "Rejected"),
    ACCEPTED("accepted", "Accepted");

    val isOpen: Boolean
        get() = this == NEW || this == APPROACHED || this == NO_REPLY

    companion object {
        fun fromWireValue(raw: String?): LeadStatus =
            entries.firstOrNull { it.wireValue == raw } ?: NEW
    }
}

enum class LeadFilter(val key: String, val label: String, val status: LeadStatus?) {
    ALL("all", "All", null),
    NEW("new", "New lead", LeadStatus.NEW),
    APPROACHED("approached", "Approached", LeadStatus.APPROACHED),
    NO_REPLY("noreply", "Not responding", LeadStatus.NO_REPLY),
    REJECTED("rejected", "Rejected", LeadStatus.REJECTED),
    ACCEPTED("accepted", "Accepted", LeadStatus.ACCEPTED),
}

@Keep
@IgnoreExtraProperties
data class Lead(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val phone: String = "",
    val address: String = "",
    val contact: String = "",
    val email: String = "",
    val serviceOffered: String = "",
    val status: String = LeadStatus.NEW.wireValue,
    val followup: String = "",
    val notes: String = "",
    val website: String = "",
    val source: String = "manual",
    val rating: String = "",
    val aiPitch: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val statusEnum: LeadStatus
        get() = LeadStatus.fromWireValue(status)
}

data class LeadDraft(
    val id: String? = null,
    val name: String = "",
    val phone: String = "",
    val address: String = "",
    val contact: String = "",
    val email: String = "",
    val serviceOffered: String = "",
    val status: LeadStatus = LeadStatus.NEW,
    val followup: String = "",
    val notes: String = "",
    val website: String = "",
    val source: String = "manual",
    val rating: String = "",
    val aiPitch: String = "",
)

data class ScrapedPlace(
    val uid: String,
    val name: String,
    val category: String = "",
    val contact: String = "",
    val phone: String = "",
    val email: String = "",
    val address: String = "",
    val website: String = "",
    val serviceOffered: String = "",
    val rating: String = "",
    val hours: String = "",
    val mapsUrl: String = "",
    val selected: Boolean = true,
)

object LeadBounds {
    const val MAX_NAME = 160
    const val MAX_PHONE = 40
    const val MAX_ADDRESS = 240
    const val MAX_CONTACT = 120
    const val MAX_EMAIL = 160
    const val MAX_SERVICE = 160
    const val MAX_FOLLOWUP = 20
    const val MAX_NOTES = 4000
    const val MAX_WEBSITE = 300
    const val MAX_SOURCE = 40
    const val MAX_RATING = 40
    const val MAX_AI_PITCH = 4000
}
