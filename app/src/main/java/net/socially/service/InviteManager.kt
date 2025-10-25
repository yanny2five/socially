package net.socially.service

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

object InviteManager {
    private val db = FirebaseFirestore.getInstance()

    suspend fun sendInvite(
        fromUid: String,
        fromName: String,
        toUid: String,
        groupId: String,
        groupName: String
    ) {
        val invitesRef = db.collection("invites")

        val existing = invitesRef
            .whereEqualTo("fromUid", fromUid)
            .whereEqualTo("toUid", toUid)
            .whereEqualTo("groupId", groupId)
            .whereEqualTo("status", "pending")
            .get()
            .await()

        if (!existing.isEmpty) {
            invitesRef.document(existing.documents.first().id).delete().await()
        }

        // Create a fresh PENDING invite immediately
        val invite = mapOf(
            "fromUid" to fromUid,
            "fromName" to fromName,
            "toUid" to toUid,
            "groupId" to groupId,
            "groupName" to groupName,
            "status" to "pending",
            "createdAt" to FieldValue.serverTimestamp()
        )

        db.collection("invites").add(invite).await()
    }
}
