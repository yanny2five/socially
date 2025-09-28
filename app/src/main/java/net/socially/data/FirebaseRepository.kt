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

    suspend fun recordProximityAndAwardPoints(ev: ProximityEvent) {
        val me = auth.currentUser?.uid ?: return
        val events = db.collection("proximityEvents")
            .document(ev.groupId)
            .collection("events")
            .document()

        val gref = db.collection("groups").document(ev.groupId)
        val uref = db.collection("users").document(me)

        db.runTransaction { trx ->
            // Record the event
            trx.set(
                events,
                mapOf(
                    "a" to ev.a,
                    "b" to ev.b,
                    "startedAt" to ev.startedAt,
                    "endedAt" to ev.endedAt,
                    "seconds" to ev.seconds,
                    "points" to ev.pointsAwarded
                )
            )

            // ✅ Only increment MY points (rules enforce this)
            trx.update(
                gref,
                mapOf("points.$me" to FieldValue.increment(ev.pointsAwarded.toLong()))
            )

            trx.update(
                uref,
                mapOf("pointsPerGroup.${ev.groupId}" to FieldValue.increment(ev.pointsAwarded.toLong()))
            )
            null
        }.await()
    }
}

