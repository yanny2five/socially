package net.socially.service

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

object BleSessionRegistry {
    private const val TAG = "BleSessionRegistry"
    private const val TIMEOUT_MS = 6000L   // consider nearby if seen within 6 s

    private val activePairs = ConcurrentHashMap<String, Long>()

    fun markActive(groupId: String, peerUid: String) {
        val key = "$groupId:$peerUid"
        activePairs[key] = System.currentTimeMillis()
        Log.v(TAG, "👀 markActive $key at ${System.currentTimeMillis()}")
    }

    fun clearInactive(groupId: String, peerUid: String) {
        activePairs.remove("$groupId:$peerUid")
    }

    fun isPeerStillNearby(groupId: String, peerUid: String): Boolean {
        val lastSeen = activePairs["$groupId:$peerUid"] ?: return false
        val delta = System.currentTimeMillis() - lastSeen
        val nearby = delta < TIMEOUT_MS
        Log.v(TAG, "Check $groupId:$peerUid nearby=$nearby (Δ=${delta}ms)")
        return nearby
    }
}
