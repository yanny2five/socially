// app/src/main/java/net/socially/data/PeerDiscovery.kt
package net.socially.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** BLE-level identity seen on air */
data class Peer(
    val groupKey: String,   // 16 hex (first 8 bytes of SHA-256(groupId))
    val userKey: String,    // 8 hex (first 4 bytes of SHA-256(uid))
    val lastSeenMs: Long
)

object PeerDiscovery {
    private const val TTL_MS = 2 * 60 * 1000L  // peers expire after 2 minutes

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _lastSeen = MutableStateFlow<Map<String, Long>>(emptyMap()) // key = "gKey:uKey"

    /** Newest-first list of current peers (drops stale automatically). */
    val peers: StateFlow<List<Peer>> = _lastSeen
        .map { map ->
            val now = System.currentTimeMillis()
            map
                .filterValues { now - it <= TTL_MS }
                .toList()
                .sortedByDescending { it.second }
                .mapNotNull { (composite, ts) ->
                    val i = composite.indexOf(':')
                    if (i <= 0) null else Peer(
                        groupKey = composite.substring(0, i),
                        userKey  = composite.substring(i + 1),
                        lastSeenMs = ts
                    )
                }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Called by BLE with composite "groupKeyHex:userKeyHex". */
    fun markSeen(composite: String, nowMs: Long = System.currentTimeMillis()) {
        val pruned = _lastSeen.value
            .filterValues { nowMs - it <= TTL_MS }
            .toMutableMap()
        pruned[composite] = nowMs
        _lastSeen.value = pruned
    }
}
