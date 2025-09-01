// app/src/main/java/net/socially/ui/PeersScreen.kt
package net.socially.ui

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.FirebaseFirestore
import net.socially.data.PeerDiscovery
import net.socially.data.Peer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeersScreen() {
    val TAG = "PeersScreen"
    val db = remember { FirebaseFirestore.getInstance() }
    val peers: List<Peer> by PeerDiscovery.peers.collectAsState()

    // caches
    val userKeyToUid = remember { mutableStateMapOf<String, String?>() } // null = resolving/failed
    val uidToName    = remember { mutableStateMapOf<String, String?>() }

    // --- Resolve userKey -> uid (try flat, then nested) ---
    LaunchedEffect(peers.map { it.userKey }.toSet()) {
        val toFetch = peers.map { it.userKey }.toSet() - userKeyToUid.keys
        toFetch.forEach { key ->
            userKeyToUid[key] = null // resolving

            // 1) flat: /userKeyIndex/{userKey}
            db.collection("userKeyIndex").document(key).get()
                .addOnSuccessListener { doc ->
                    val flatUid = doc.getString("uid")
                    if (flatUid != null) {
                        userKeyToUid[key] = flatUid
                    } else {
                        // 2) nested: /userKeyIndex/items/keys/{userKey}
                        db.collection("userKeyIndex").document("items")
                            .collection("keys").document(key).get()
                            .addOnSuccessListener { nested ->
                                val nestedUid = nested.getString("uid")
                                if (nestedUid != null) {
                                    userKeyToUid[key] = nestedUid
                                } else {
                                    Log.w(TAG, "No uid for userKey=$key in flat or nested index")
                                    userKeyToUid[key] = null
                                }
                            }
                            .addOnFailureListener { e ->
                                Log.w(TAG, "Nested index read failed for $key", e)
                                userKeyToUid[key] = null
                            }
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Flat index read failed for $key", e)
                    // try nested on failure too
                    db.collection("userKeyIndex").document("items")
                        .collection("keys").document(key).get()
                        .addOnSuccessListener { nested ->
                            userKeyToUid[key] = nested.getString("uid")
                        }
                        .addOnFailureListener { e2 ->
                            Log.w(TAG, "Nested index read failed for $key (after flat fail)", e2)
                            userKeyToUid[key] = null
                        }
                }
        }
    }

    // --- Resolve uid -> displayName/email ---
    LaunchedEffect(userKeyToUid.values.toSet()) {
        userKeyToUid.values.forEach { uid ->
            if (!uid.isNullOrBlank() && !uidToName.containsKey(uid)) {
                uidToName[uid] = null // resolving
                db.collection("users").document(uid).get()
                    .addOnSuccessListener { doc ->
                        val friendly = doc.getString("displayName")
                            ?: doc.getString("email")
                            ?: shortUid(uid)
                        uidToName[uid] = friendly
                    }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "users/$uid read failed", e)
                        uidToName[uid] = shortUid(uid)
                    }
            }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Nearby Peers") }) }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp)) {
            Text("Currently discovered (BLE)", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))

            if (peers.isEmpty()) {
                Text("No peers yet — make sure Bluetooth is on and the service is running.")
                return@Column
            }

            // Header
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text("User",    modifier = Modifier.weight(0.45f), fontWeight = FontWeight.SemiBold)
                Text("User ID", modifier = Modifier.weight(0.40f), fontWeight = FontWeight.SemiBold)
                Text("Visible", modifier = Modifier.weight(0.15f), fontWeight = FontWeight.SemiBold)
            }
            Divider()

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(peers, key = { it.groupKey + ":" + it.userKey }) { p ->
                    val uid = userKeyToUid[p.userKey]
                    val name = uid?.let { uidToName[it] }

                    val userText = when {
                        name != null       -> name                   // resolved
                        uid != null        -> "…"                     // name resolving
                        else               -> "Unknown"               // no mapping
                    }
                    val uidText = uid?.let(::shortUid) ?: "key:${p.userKey.uppercase()}"

                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(userText, modifier = Modifier.weight(0.45f))
                            Text(uidText,  modifier = Modifier.weight(0.40f))
                            Text(elapsed(p.lastSeenMs), modifier = Modifier.weight(0.15f))
                        }
                    }
                }
            }
        }
    }
}

private fun shortUid(uid: String) =
    if (uid.length > 10) uid.take(6) + "…" + uid.takeLast(4) else uid

@Composable
private fun elapsed(tsMs: Long): String {
    val secs = ((System.currentTimeMillis() - tsMs) / 1000).coerceAtLeast(0)
    return when {
        secs < 60    -> "${secs}s"
        secs < 3600  -> "${secs / 60}m"
        else         -> "${secs / 3600}h"
    }
}
