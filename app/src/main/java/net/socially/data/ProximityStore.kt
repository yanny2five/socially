// app/src/main/java/net/socially/data/ProximityStore.kt
package net.socially.data

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ProximityStore(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {

    private val handler = Handler(Looper.getMainLooper())

    /**
     * Publish short-lived mappings used by the app’s proximity features.
     *
     * - /hashIndex/byHash/items/{hash} -> { uid, bucket, updatedAt }
     * - /hashIndex/byUid/items/{uid}   -> { hash, bucket, updatedAt }
     *
     * Uses a 5-minute time bucket and 8-byte (16-hex) ephemeral hash.
     */
    fun ensureHashMappings(uid: String, groups: List<String>, attempt: Int = 0) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            if (attempt < 5) {
                Log.w(TAG, "Auth not ready; retry ensureHashMappings in 750ms (attempt $attempt)")
                handler.postDelayed({ ensureHashMappings(uid, groups, attempt + 1) }, 750)
            } else {
                Log.w(TAG, "Auth still null; skipping ensureHashMappings")
            }
            return
        }
        if (user.uid != uid) {
            // Wait until the signed-in user matches the uid we were asked to map
            if (attempt < 5) {
                Log.w(TAG, "Auth uid mismatch (${user.uid} != $uid); retry in 750ms (attempt $attempt)")
                handler.postDelayed({ ensureHashMappings(uid, groups, attempt + 1) }, 750)
            } else {
                Log.w(TAG, "Auth uid mismatch after retries; skipping ensureHashMappings")
            }
            return
        }

        val bucket = currentBucket()
        val hash = computeEphemeralHash(uid, bucket)
        val now = Timestamp.now()

        db.collection("hashIndex").document("byHash").collection("items").document(hash)
            .set(mapOf("uid" to user.uid, "bucket" to bucket, "updatedAt" to now), SetOptions.merge())
            .addOnFailureListener { e -> Log.w(TAG, "ensureHashMappings/byHash failed", e) }

        db.collection("hashIndex").document("byUid").collection("items").document(user.uid)
            .set(mapOf("hash" to hash, "bucket" to bucket, "updatedAt" to now), SetOptions.merge())
            .addOnFailureListener { e -> Log.w(TAG, "ensureHashMappings/byUid failed", e) }
    }

    /**
     * Write a stable mapping from the 32-bit BLE userKey (first 4 bytes of SHA-256(uid))
     * to the full Firebase uid so the UI can resolve names.
     *
     * Paths (choose one in your rules; we write both for compatibility):
     * - Flat:    /userKeyIndex/{userKeyHex} -> { uid, updatedAt }
     * - Nested:  /userKeyIndex/items/keys/{userKeyHex} -> { uid, updatedAt }
     */
    fun ensureUserKeyMapping(uid: String, attempt: Int = 0) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            if (attempt < 5) {
                Log.w(TAG, "Auth not ready; retry ensureUserKeyMapping in 750ms (attempt $attempt)")
                handler.postDelayed({ ensureUserKeyMapping(uid, attempt + 1) }, 750)
            } else {
                Log.w(TAG, "Auth still null; skipping ensureUserKeyMapping")
            }
            return
        }
        if (user.uid != uid) {
            if (attempt < 5) {
                Log.w(TAG, "Auth uid mismatch (${user.uid} != $uid); retry ensureUserKeyMapping (attempt $attempt)")
                handler.postDelayed({ ensureUserKeyMapping(uid, attempt + 1) }, 750)
            } else {
                Log.w(TAG, "Auth uid mismatch after retries; skipping ensureUserKeyMapping")
            }
            return
        }

        val now = Timestamp.now()
        val key = userKey32Hex(uid)

        // Flat doc variant
        db.collection("userKeyIndex")
            .document(key)
            .set(mapOf("uid" to uid, "updatedAt" to now), SetOptions.merge())
            .addOnFailureListener { e -> Log.w(TAG, "ensureUserKeyMapping(flat) failed", e) }

        // Nested subcollection variant
        db.collection("userKeyIndex").document("items").collection("keys")
            .document(key)
            .set(mapOf("uid" to uid, "updatedAt" to now), SetOptions.merge())
            .addOnFailureListener { e -> Log.w(TAG, "ensureUserKeyMapping(nested) failed", e) }
    }

    /**
     * Record a single proximity event (peer's ephemeral hash seen now).
     * Stored under a time-bucket doc to keep collections bounded.
     */
    fun recordProximityHash(peerHash: String) {
        val user = FirebaseAuth.getInstance().currentUser ?: return // skip until signed in
        val bucket = currentBucket()
        db.collection("proximityEvents").document(bucket.toString()).collection("events")
            .add(mapOf("hash" to peerHash, "ts" to Timestamp.now(), "uid" to user.uid))
            .addOnFailureListener { e -> Log.w(TAG, "recordProximityHash failed", e) }
    }

    companion object {
        private const val TAG = "ProximityStore"

        /** Current bucket index for a rolling window (default 5 minutes). */
        fun currentBucket(windowMinutes: Long = 5): Long {
            val nowSec = System.currentTimeMillis() / 1000
            val window = TimeUnit.MINUTES.toSeconds(windowMinutes)
            return nowSec / window
        }

        /** 8-byte (16-hex) ephemeral hash for the (uid, bucket) pair. */
        fun computeEphemeralHash(uid: String, bucket: Long): String {
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest("$uid:$bucket".toByteArray())
                .copyOf(8)
            return bytes.joinToString("") { b -> "%02x".format(b) }
        }

        /** 4-byte (8-hex) userKey used in BLE payloads. */
        fun userKey32Hex(uid: String): String {
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest(uid.toByteArray())
                .copyOf(4)
            return bytes.joinToString("") { b -> "%02x".format(b) }
        }
    }
}
