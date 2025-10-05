package net.socially.service

import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

object ProximityScorer {
    private const val TAG = "ProximityScorer"
    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()

    fun recordSeen(groupId: String, peerUid: String) {
        val uid = auth.currentUser?.uid ?: return
        val groupRef = db.collection("groups").document(groupId)

        db.runTransaction { tx ->
            val snap = tx.get(groupRef)

            // ✅ Use strongly typed MutableMap<String, Long>
            val points: MutableMap<String, Long> =
                (snap.get("points") as? Map<*, *>)?.mapNotNull { (k, v) ->
                    val key = k as? String
                    val value = when (v) {
                        is Number -> v.toLong()
                        else -> 0L
                    }
                    if (key != null) key to value else null
                }?.toMap()?.toMutableMap() ?: mutableMapOf()

            // Add 10 points for the current user
            val current = points[uid] ?: 0L
            points[uid] = current + 10

            // ✅ Update group document
            if (!snap.exists()) {
                tx.set(
                    groupRef,
                    mapOf(
                        "name" to "Default Group",
                        "members" to listOf(uid),
                        "points" to points
                    ),
                    SetOptions.merge()
                )
            } else {
                tx.update(groupRef, mapOf("points" to points))
            }
        }.addOnSuccessListener {
            Log.d(TAG, "Updated points in $groupId for $uid")
        }.addOnFailureListener { e ->
            Log.w(TAG, "Failed to update points in $groupId", e)
        }

        // Log proximity event
        val event = mapOf(
            "hash" to peerUid,
            "ts" to Timestamp.now()
        )
        db.collection("proximityEvents").document(groupId)
            .collection("events").add(event)
            .addOnSuccessListener {
                Log.d(TAG, "Logged proximity event in $groupId")
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to log proximity event", e)
            }
    }
}
