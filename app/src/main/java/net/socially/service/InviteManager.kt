package net.socially.service

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

object InviteManager {
    private val db = FirebaseFirestore.getInstance()

    // Accept invite → add user to group + mark invite as accepted
    suspend fun acceptInvite(inviteId: String, groupId: String, userUid: String) {
        val groupRef = db.collection("groups").document(groupId)
        val inviteRef = db.collection("invites").document(inviteId)

        db.runTransaction { tx ->
            val groupSnap = tx.get(groupRef)
            if (!groupSnap.exists()) {
                throw Exception("Group no longer exists")
            }

            val members = (groupSnap.get("members") as? List<String>)?.toMutableList() ?: mutableListOf()
            if (!members.contains(userUid)) {
                tx.update(groupRef, "members", FieldValue.arrayUnion(userUid))
            }

            tx.update(inviteRef, "status", "accepted")
        }.await()
    }

    // Decline invite → just mark declined
    suspend fun declineInvite(inviteId: String) {
        db.collection("invites").document(inviteId)
            .update("status", "declined")
            .await()
    }
}
