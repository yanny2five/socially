package net.socially.data

import net.socially.data.model.ProximityEvent
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

class FirebaseRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    fun currentUid(): String? = auth.currentUser?.uid

    suspend fun signInAnonymously() {
        auth.signInAnonymously().await()
    }

    suspend fun signOut() { auth.signOut() }

    suspend fun joinGroups(uid: String, groups: List<String>) {
        val userRef = db.collection("users").document(uid)
        val batch = db.batch()
        batch.set(
            userRef,
            mapOf("uid" to uid, "groups" to groups),
            com.google.firebase.firestore.SetOptions.merge()
        )

        groups.forEach { gid ->
            val gref = db.collection("groups").document(gid)
            batch.set(
                gref,
                mapOf(
                    "id" to gid,
                    "members" to FieldValue.arrayUnion(uid),
                    "points.$uid" to 0L // ✅ ensure entry exists
                ),
                com.google.firebase.firestore.SetOptions.merge()
            )
        }
        batch.commit().await()
    }

    // --- MODIFIED FUNCTION START ---
    suspend fun recordProximityAndAwardPoints(ev: ProximityEvent) {
        // Ensure both UIDs in the event are valid
        if (ev.a.isBlank() || ev.b.isBlank()) return

        val gref = db.collection("groups").document(ev.groupId)
        val events = gref.collection("proximityEvents").document()

        // Get references to both user documents
        val userRefA = db.collection("users").document(ev.a)
        val userRefB = db.collection("users").document(ev.b)

        val points = ev.pointsAwarded.toLong()
        val increment = FieldValue.increment(points)

        // Use a batched write to ensure all updates succeed or fail together.
        db.runBatch { batch ->
            // 1. Record the raw proximity event for history
            batch.set(
                events,
                mapOf(
                    "a" to ev.a,
                    "b" to ev.b,
                    "startedAt" to ev.startedAt,
                    "endedAt" to ev.endedAt,
                    "seconds" to ev.seconds,
                    "points" to points
                )
            )

            // 2. Increment points for BOTH users in the group's leaderboard
            batch.update(gref, "points.${ev.a}", increment)
            batch.update(gref, "points.${ev.b}", increment)


            // 3. Increment points for BOTH users in their individual user documents
            batch.update(userRefA, "pointsPerGroup.${ev.groupId}", increment)
            batch.update(userRefB, "pointsPerGroup.${ev.groupId}", increment)

        }.await()
    }
    // --- MODIFIED FUNCTION END ---
}
