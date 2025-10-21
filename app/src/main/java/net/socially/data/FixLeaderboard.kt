package net.socially.tools

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await

object FixLeaderboard {
    private const val TAG = "FixLeaderboard"
    private val db = FirebaseFirestore.getInstance()

    @JvmStatic
    fun main() = runBlocking {
        fixLeaderboard()
    }

    private suspend fun fixLeaderboard() {
        val groups = db.collection("groups").get().await()
        for (group in groups.documents) {
            val points = group.get("points") as? Map<String, Long> ?: continue
            val newPoints = mutableMapOf<String, Long>()
            var changed = false

            for ((key, value) in points) {
                val uid = resolveUidFromHash(key)
                if (uid != null && uid != key) {
                    newPoints[uid] = (newPoints[uid] ?: 0) + value
                    changed = true
                    Log.d(TAG, "Migrated $key → $uid (+$value)")
                } else {
                    newPoints[key] = (newPoints[key] ?: 0) + value
                }
            }

            if (changed) {
                db.collection("groups").document(group.id)
                    .update("points", newPoints)
                    .await()
                Log.d(TAG, "✅ Updated group ${group.id}")
            }
        }
    }

    private suspend fun resolveUidFromHash(hashKey: String): String? {
        return try {
            val doc = db.collection("userKeyIndex").document(hashKey).get().await()
            doc.getString("uid")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resolve UID for $hashKey", e)
            null
        }
    }
}
