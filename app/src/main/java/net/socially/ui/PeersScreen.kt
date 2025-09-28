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

    val userKeyToUid = remember { mutableStateMapOf<String, String?>() }
    val uidToName = remember { mutableStateMapOf<String, String?>() }

    // Resolve userKey -> uid (flat index only)
    LaunchedEffect(peers.map { it.userKey }.toSet()) {
        val toFetch = peers.map { it.userKey }.toSet() - userKeyToUid.keys
        toFetch.forEach { key ->
            userKeyToUid[key] = null
            db.collection("userKeyIndex").document(key).get()
                .addOnSuccessListener { doc ->
                    userKeyToUid[key] = doc.getString("uid")
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "userKeyIndex read failed for $key", e)
                    userKeyToUid[key] = null
                }
        }
    }

    // Resolve uid -> displayName/email
    LaunchedEffect(userKeyToUid.values.toSet()) {
        userKeyToUid.values.forEach { uid ->
            if (!uid.isNullOrBlank() && !uidToName.containsKey(uid)) {
                uidToName[uid] = null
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

            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text("User", modifier = Modifier.weight(0.45f), fontWeight = FontWeight.SemiBold)
                Text("User ID", modifier = Modifier.weight(0.40f), fontWeight = FontWeight.SemiBold)
                Text("Visible", modifier = Modifier.weight(0.15f), fontWeight = FontWeight.SemiBold)
            }
            Divider()

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(peers, key = { it.groupKey + ":" + it.userKey }) { p ->
                    val uid = userKeyToUid[p.userKey]
                    val name = uid?.let { uidToName[it] }

                    val userText = when {
                        name != null -> name
                        uid != null -> "…"
                        else -> "Unknown"
                    }
                    val uidText = uid?.let(::shortUid) ?: "key:${p.userKey.uppercase()}"

                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(userText, modifier = Modifier.weight(0.45f))
                            Text(uidText, modifier = Modifier.weight(0.40f))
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
        secs < 60 -> "${secs}s"
        secs < 3600 -> "${secs / 60}m"
        else -> "${secs / 3600}h"
    }
}
