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

    suspend fun signOut() {
        auth.signOut()
    }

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
            val snap = gref.get().await()
            if (snap.exists()) {
                val members = (snap.get("members") as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                val newMembers = (members + uid).distinct()
                batch.set(
                    gref,
                    mapOf("members" to newMembers),
                    com.google.firebase.firestore.SetOptions.merge()
                )
            } else {
                batch.set(
                    gref,
                    mapOf(
                        "name" to gid, // fallback: use gid as name
                        "members" to listOf(uid)
                    )
                )
            }
        }

        batch.commit().await()
    }

    suspend fun recordProximityAndAwardPoints(ev: ProximityEvent) {
        val bucket = ProximityStore.currentBucket()
        val eventRef = db.collection("proximityEvents").document(bucket.toString())
            .collection("events").document()

        val urefA = db.collection("users").document(ev.a)
        val urefB = db.collection("users").document(ev.b)
        val gref = db.collection("groups").document(ev.groupId)

        db.runTransaction { trx ->
            trx.set(
                eventRef,
                mapOf(
                    "hash" to ProximityStore.computeEphemeralHash(ev.a, bucket),
                    "ts" to com.google.firebase.Timestamp.now(),
                    "a" to ev.a,
                    "b" to ev.b,
                    "startedAt" to ev.startedAt,
                    "endedAt" to ev.endedAt,
                    "seconds" to ev.seconds,
                    "points" to ev.pointsAwarded
                )
            )

            trx.update(
                urefA,
                mapOf("pointsPerGroup.${ev.groupId}" to FieldValue.increment(ev.pointsAwarded.toLong()))
            )
            trx.update(
                urefB,
                mapOf("pointsPerGroup.${ev.groupId}" to FieldValue.increment(ev.pointsAwarded.toLong()))
            )
            trx.update(
                gref,
                mapOf(
                    "points.${ev.a}" to FieldValue.increment(ev.pointsAwarded.toLong()),
                    "points.${ev.b}" to FieldValue.increment(ev.pointsAwarded.toLong())
                )
            )
            null
        }.await()
    }
}
