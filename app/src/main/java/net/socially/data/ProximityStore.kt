package net.socially.data

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import net.socially.ble.BleProximityManager
import net.socially.ble.BleProximityManager.SessionEvent
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await

/**
 * Process-wide in-memory store that:
 *  - mirrors live peers from BleProximityManager
 *  - aggregates time spent per peer (since process start)
 *  - resolves userHash->uid and groupHash->groupId so UI can show IDs (not hashes)
 *
 * Firestore reverse index (create these collections and populate server-side once per user/group):
 *   hashIndex/users32/{hash8hex} -> { uid: "abc..." }
 *   hashIndex/groups64/{hash16hex} -> { groupId: "groupA" }
 */
object ProximityStore {

    data class PeerKey(val groupHashHex: String, val userHashHex: String)

    data class PeerLive(
        val key: PeerKey,
        val uid: String?,        // resolved
        val groupId: String?,    // resolved
        val rssiEma: Int,
        val lastSeenAt: Long
    )

    data class PeerTotal(
        val key: PeerKey,
        val uid: String?,        // resolved
        val groupId: String?,    // resolved
        val totalMillis: Long,   // includes active session time (now - started) if active
        val active: Boolean
    )

    private val TAG = "ProximityStore"

    private lateinit var appScope: CoroutineScope
    private lateinit var db: FirebaseFirestore
    private lateinit var auth: FirebaseAuth

    // live peers from BLE (keyed by "<groupHash>:<userHash>")
    private val _peersLive = MutableStateFlow<Map<PeerKey, Pair<Int, Long>>>(emptyMap())
    val peersLive: StateFlow<List<PeerLive>> =
        _peersLive
            .map { map ->
                map.map { (k, v) ->
                    PeerLive(
                        key = k,
                        uid = userIdCache[k.userHashHex],
                        groupId = groupIdCache[k.groupHashHex],
                        rssiEma = v.first,
                        lastSeenAt = v.second
                    )
                }.sortedByDescending { it.lastSeenAt }
            }
            .stateIn(CoroutineScope(Dispatchers.Default), SharingStarted.Eagerly, emptyList())

    // session accounting
    private val activeStarts = ConcurrentHashMap<PeerKey, Long>()          // startedAt for active sessions
    private val totals = ConcurrentHashMap<PeerKey, Long>()                // accumulated ended durations

    private val _totalsFlow = MutableStateFlow<Map<PeerKey, Pair<Long, Boolean>>>(emptyMap())
    val peerTotals: StateFlow<List<PeerTotal>> =
        _totalsFlow
            .map { map ->
                val now = System.currentTimeMillis()
                map.map { (k, v) ->
                    val base = v.first
                    val active = v.second
                    val withActive = if (active) {
                        val start = activeStarts[k] ?: 0L
                        base + max(0, now - start)
                    } else base
                    PeerTotal(
                        key = k,
                        uid = userIdCache[k.userHashHex],
                        groupId = groupIdCache[k.groupHashHex],
                        totalMillis = withActive,
                        active = active
                    )
                }.sortedByDescending { it.totalMillis }
            }
            .stateIn(CoroutineScope(Dispatchers.Default), SharingStarted.Eagerly, emptyList())

    // --- reverse index caches (hash -> id) ---
    private val userIdCache = ConcurrentHashMap<String, String>()
    private val groupIdCache = ConcurrentHashMap<String, String>()

    fun init(context: Context, scope: CoroutineScope, firebaseAuth: FirebaseAuth, firestore: FirebaseFirestore) {
        if (this::appScope.isInitialized) return
        appScope = scope
        auth = firebaseAuth
        db = firestore
    }

    fun attachBle(ble: BleProximityManager) {
        // Mirror live peers
        appScope.launch {
            ble.peers.collect { source: Map<String, net.socially.ble.BleProximityManager.Peer> ->
                val out: MutableMap<PeerKey, Pair<Int, Long>> = mutableMapOf()
                source.forEach { (composite, peer) ->
                    // composite is "<groupHashHex>:<userHashHex>"
                    val parts = composite.split(':')
                    if (parts.size == 2) {
                        val key = PeerKey(groupHashHex = parts[0], userHashHex = parts[1])
                        out[key] = peer.rssiEma to peer.lastSeenAt
                        // Kick off reverse resolution for UI (UID/groupId)
                        maybeResolveUser(key.userHashHex)
                        maybeResolveGroup(key.groupHashHex)
                    }
                }
                _peersLive.value = out
            }
        }

        // Accumulate session events
        appScope.launch {
            ble.sessionEvents.collect { ev ->
                when (ev) {
                    is net.socially.ble.BleProximityManager.SessionEvent.Started -> {
                        val key = PeerKey(ev.groupKey, ev.userKey)
                        activeStarts[key] = ev.startedAt
                        val cur = totals[key] ?: 0L
                        _totalsFlow.value = _totalsFlow.value.toMutableMap().apply {
                            put(key, cur to true)
                        }
                        maybeResolveUser(ev.userKey)
                        maybeResolveGroup(ev.groupKey)
                    }
                    is net.socially.ble.BleProximityManager.SessionEvent.Ended -> {
                        val key = PeerKey(ev.groupKey, ev.userKey)
                        activeStarts.remove(key)
                        val prior = totals[key] ?: 0L
                        totals[key] = prior + ev.durationMillis
                        _totalsFlow.value = _totalsFlow.value.toMutableMap().apply {
                            put(key, totals[key]!! to false)
                        }
                    }
                }
            }
        }
    }

    // --- leaderboard helpers ---

    /** Totals filtered to a specific groupId (resolved). */
    fun totalsForGroup(groupId: String): Flow<List<PeerTotal>> =
        peerTotals.map { list -> list.filter { it.groupId == groupId } }

    /** Live peers filtered to a specific groupId (resolved). */
    fun peersForGroup(groupId: String): Flow<List<PeerLive>> =
        peersLive.map { list -> list.filter { it.groupId == groupId } }

    // --- resolution ---

    private fun maybeResolveUser(userHashHex: String) {
        if (userIdCache.containsKey(userHashHex)) return
        appScope.launch {
            try {
                val snap = db.collection("hashIndex").document("users32")
                    .collection("byHash").document(userHashHex).get().await()
                val uid = snap.getString("uid")
                if (!uid.isNullOrBlank()) {
                    userIdCache[userHashHex] = uid
                    // Push refresh
                    _peersLive.value = _peersLive.value.toMap()
                    _totalsFlow.value = _totalsFlow.value.toMap()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "resolve user hash=$userHashHex failed", t)
            }
        }
    }

    private fun maybeResolveGroup(groupHashHex: String) {
        if (groupIdCache.containsKey(groupHashHex)) return
        appScope.launch {
            try {
                val snap = db.collection("hashIndex").document("groups64")
                    .collection("byHash").document(groupHashHex).get().await()
                val gid = snap.getString("groupId")
                if (!gid.isNullOrBlank()) {
                    groupIdCache[groupHashHex] = gid
                    _peersLive.value = _peersLive.value.toMap()
                    _totalsFlow.value = _totalsFlow.value.toMap()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "resolve group hash=$groupHashHex failed", t)
            }
        }
    }

    /** Create/refresh reverse-index docs so UI can resolve hashes to real IDs. */
    fun ensureHashMappings(uid: String, groups: List<String>) {
        if (!this::appScope.isInitialized) return
        appScope.launch {
            try {
                // --- user (32-bit) ---
                val uHex = net.socially.ble.BleProximityManager.shortHash32(uid).toHex()
                db.collection("hashIndex").document("users32")
                    .collection("byHash").document(uHex)
                    .set(mapOf("uid" to uid), SetOptions.merge()).await()
                userIdCache[uHex] = uid

                // --- groups (64-bit) ---
                for (gid in groups.distinct()) {
                    val gHex = net.socially.ble.BleProximityManager.shortHash64(gid).toHex()
                    db.collection("hashIndex").document("groups64")
                        .collection("byHash").document(gHex)
                        .set(mapOf("groupId" to gid), SetOptions.merge()).await()
                    groupIdCache[gHex] = gid
                }

                // Nudge observers so UI shows real IDs immediately
                _peersLive.value = _peersLive.value.toMap()
                _totalsFlow.value = _totalsFlow.value.toMap()
                Log.d(TAG, "ensureHashMappings: wrote user=$uHex and ${groups.size} group maps")
            } catch (t: Throwable) {
                Log.w(TAG, "ensureHashMappings failed", t)
            }
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { b -> "%02x".format(b) }
}
