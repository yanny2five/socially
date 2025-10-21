package net.socially.service

import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap

object ProximityScorer {
    private const val TAG = "ProximityScorer"
    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val scoringJobs = ConcurrentHashMap<String, Job>()
    private val cooldowns = ConcurrentHashMap<String, Long>()
    private val uidCache = ConcurrentHashMap<String, String>()

    private const val CHECK_INTERVAL_MS = 2000L
    private const val ACTIVE_THRESHOLD_MS = 10000L
    private const val MAX_LOST_MS = 25000L
    private const val COOLDOWN_MS = 60000L

    fun startScoring(groupKey: String, userKey: String, mappedGroupId: String) {
        val key = "$groupKey:$userKey"
        if (scoringJobs.containsKey(key)) return

        Log.d(TAG, "🟢 Start scoring for $mappedGroupId:$userKey")
        scoringJobs[key] = scope.launch {
            var activeDuration = 0L
            var lastSeenOk = System.currentTimeMillis()

            while (isActive) {
                delay(CHECK_INTERVAL_MS)
                val nearby = BleSessionRegistry.isPeerStillNearby(groupKey, userKey)
                val now = System.currentTimeMillis()

                if (nearby) {
                    activeDuration += CHECK_INTERVAL_MS
                    lastSeenOk = now
                    Log.d(TAG, "⏱️ Check $groupKey:$userKey nearby=true active=${activeDuration}ms")

                    if (activeDuration >= ACTIVE_THRESHOLD_MS) {
                        val cooldownUntil = cooldowns[key] ?: 0L
                        if (now >= cooldownUntil) {
                            awardPoints(mappedGroupId, userKey)
                            cooldowns[key] = now + COOLDOWN_MS
                        }
                        activeDuration = 0L
                    }
                } else if (now - lastSeenOk > MAX_LOST_MS) {
                    Log.d(TAG, "❄️ Lost contact >${MAX_LOST_MS}ms, resetting $mappedGroupId:$userKey")
                    activeDuration = 0L
                }
            }
        }
    }

    /** Resolve a BLE hash key to the real Firebase UID using userKeyIndex */
    private suspend fun resolveUidFromHash(hashKey: String): String? {
        uidCache[hashKey]?.let { return it } // Use cached value if available
        return try {
            val doc = db.collection("userKeyIndex").document(hashKey).get().await()
            val uid = doc.getString("uid")
            if (uid != null) {
                uidCache[hashKey] = uid
                uid
            } else {
                Log.w(TAG, "⚠️ No UID found for hashKey=$hashKey")
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "❌ Failed to resolve UID for $hashKey", e)
            null
        }
    }

    /** Award +10 points to both me and the peer, after resolving hash→uid */
    private suspend fun awardPoints(groupId: String, peerKey: String) {
        val myUid = auth.currentUser?.uid ?: return
        val peerUid = resolveUidFromHash(peerKey) ?: run {
            Log.w(TAG, "⚠️ Could not resolve peer UID for $peerKey — skipping points")
            return
        }

        try {
            val groupRef = db.collection("groups").document(groupId)
            db.runTransaction { tx ->
                val snap = tx.get(groupRef)
                val points = (snap.get("points") as? Map<String, Long>)?.toMutableMap() ?: mutableMapOf()
                points[myUid] = (points[myUid] ?: 0) + 5
                points[peerUid] = (points[peerUid] ?: 0) + 5
                tx.set(groupRef, mapOf("points" to points), SetOptions.merge())
            }.await()

            db.collection("proximityEvents").document(groupId)
                .collection("events").add(
                    mapOf("hash" to "$groupId:$peerUid", "ts" to Timestamp.now())
                )

            Log.d(TAG, "⭐ Awarded +10 points each in group=$groupId for $myUid and $peerUid")
        } catch (e: Exception) {
            Log.w(TAG, "❌ Failed to award points for $groupId/$peerUid", e)
        }
    }

    fun stopScoring(groupKey: String, userKey: String) {
        val key = "$groupKey:$userKey"
        scoringJobs.remove(key)?.cancel()
        cooldowns.remove(key)
        Log.d(TAG, "🔴 Stopped scoring for $key")
    }

    fun stopAll() {
        scoringJobs.values.forEach { it.cancel() }
        scoringJobs.clear()
        cooldowns.clear()
        uidCache.clear()
    }
}
