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
    private val uidCache = ConcurrentHashMap<String, String>()
    private val runningLocks = ConcurrentHashMap<String, Boolean>() // hard lock per pair

    private const val CHECK_INTERVAL_MS = 2000L
    private const val AWARD_INTERVAL_MS = 10000L   // every 10 seconds
    private const val MAX_LOST_MS = 25000L

    fun startScoring(groupKey: String, userKey: String, mappedGroupId: String) {
        val key = "$groupKey:$userKey"

        // prevent duplicates while cancel is still processing
        if (runningLocks.containsKey(key)) {
            Log.d(TAG, "⏳ Already scoring $key, skipping new start")
            return
        }
        runningLocks[key] = true
        scoringJobs[key]?.cancel()

        Log.d(TAG, "🟢 Start scoring for $mappedGroupId:$userKey")

        val job = scope.launch {
            var lastAward = System.currentTimeMillis()
            var lastSeen = System.currentTimeMillis()

            while (isActive) {
                delay(CHECK_INTERVAL_MS)
                val nearby = BleSessionRegistry.isPeerStillNearby(groupKey, userKey)
                val now = System.currentTimeMillis()

                if (nearby) {
                    lastSeen = now

                    if (now - lastAward >= AWARD_INTERVAL_MS) {
                        awardPointsIfOwner(mappedGroupId, userKey, groupKey)
                        lastAward = now
                    }
                } else if (now - lastSeen > MAX_LOST_MS) {
                    Log.d(TAG, "❄️ Lost $key for too long, stopping scoring")
                    break
                }
            }

            scoringJobs.remove(key)
            runningLocks.remove(key)
        }

        scoringJobs[key] = job
    }

    /** Only one side (owner) should award points */
    private suspend fun awardPointsIfOwner(groupId: String, peerKey: String, groupKey: String) {
        val myUid = waitForAuthReady() ?: return
        val peerUid = resolveUidFromHash(peerKey) ?: return

        // Ownership rule: only the lexicographically smaller UID does the awarding
        if (myUid > peerUid) {
            Log.d(TAG, "🙅 Not owner for $peerUid (myUid=$myUid), skipping award")
            return
        }

        // Proceed to actually award
        awardPointsSafely(groupId, myUid, peerUid, groupKey)
    }

    private suspend fun resolveUidFromHash(hashKey: String): String? {
        uidCache[hashKey]?.let { return it }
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

    /** Actually apply points */
    private suspend fun awardPointsSafely(groupId: String, myUid: String, peerUid: String, groupKey: String) {
        try {
            val groupRef = db.collection("groups").document(groupId)
            db.runTransaction { tx ->
                val snap = tx.get(groupRef)
                val points = (snap.get("points") as? Map<String, Long>)?.toMutableMap() ?: mutableMapOf()
                points[myUid] = (points[myUid] ?: 0) + 10
                points[peerUid] = (points[peerUid] ?: 0) + 10
                tx.set(groupRef, mapOf("points" to points), SetOptions.merge())
            }.await()

            db.collection("proximityEvents")
                .document(groupKey)
                .collection("events")
                .add(mapOf("hash" to peerUid, "ts" to Timestamp.now()))
                .await()

            Log.d(TAG, "⭐ Awarded +10 points each for group=$groupId ($myUid, $peerUid)")
        } catch (e: Exception) {
            Log.w(TAG, "❌ Failed to award points for $groupId/$peerUid", e)
        }
    }

    private suspend fun waitForAuthReady(maxWaitMs: Long = 3000L): String? {
        val start = System.currentTimeMillis()
        while (auth.currentUser == null && System.currentTimeMillis() - start < maxWaitMs) {
            delay(100)
        }
        return auth.currentUser?.uid
    }

    fun stopScoring(groupKey: String, userKey: String) {
        val key = "$groupKey:$userKey"
        scoringJobs.remove(key)?.cancel()
        runningLocks.remove(key)
        Log.d(TAG, "🔴 Stopped scoring for $key")
    }

    fun stopAll() {
        scoringJobs.values.forEach { it.cancel() }
        scoringJobs.clear()
        runningLocks.clear()
        uidCache.clear()
    }
}
