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
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import net.socially.data.PeerDiscovery
import net.socially.data.Peer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeersScreen() {
    val TAG = "PeersScreen"
    val db = remember { FirebaseFirestore.getInstance() }
    val auth = remember { FirebaseAuth.getInstance() }
    val user = auth.currentUser ?: return

    val peers: List<Peer> by PeerDiscovery.peers.collectAsState()

    val userKeyToUid = remember { mutableStateMapOf<String, String?>() }
    val uidToName = remember { mutableStateMapOf<String, String?>() }

    // 🔄 Track user's current groups in real time (IDs)
    var currentGroupIds by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(user.uid) {
        db.collection("groups")
            .whereArrayContains("members", user.uid)
            .addSnapshotListener { snap, e ->
                if (e != null) {
                    Log.w(TAG, "Group listener error", e)
                    return@addSnapshotListener
                }
                currentGroupIds = snap?.documents?.map { it.id } ?: emptyList()
                Log.d(TAG, "Now in groups: $currentGroupIds")
            }
    }

    // Resolve userKey -> uid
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

    // ✅ Filter peers by comparing BLE groupKey (8-byte hex of groupId) to hashed current group IDs
    val visiblePeers = remember(peers, currentGroupIds) {
        val groupKeySet = currentGroupIds.map(::shortHash64Hex).toSet()
        peers.filter { p -> p.groupKey in groupKeySet }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Nearby Peers") }) }) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(16.dp)
        ) {
            if (visiblePeers.isEmpty()) {
                Text(
                    if (currentGroupIds.isEmpty())
                        "You’re not in any groups right now."
                    else
                        "No peers nearby in your current groups.\nTurn on Bluetooth and make sure others are using the app.",
                    style = MaterialTheme.typography.bodyMedium
                )
                return@Column
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text("User", modifier = Modifier.weight(0.5f), fontWeight = FontWeight.SemiBold)
                Text("UID", modifier = Modifier.weight(0.5f), fontWeight = FontWeight.SemiBold)
            }
            Divider()

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visiblePeers, key = { it.groupKey + ":" + it.userKey }) { p ->
                    val uid = userKeyToUid[p.userKey]
                    val name = uid?.let { uidToName[it] } ?: "Unknown"
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                uid?.let(::shortUid) ?: "key:${p.userKey.uppercase()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun shortUid(uid: String) =
    if (uid.length > 10) uid.take(6) + "…" + uid.takeLast(4) else uid

// ✅ Same hashing used elsewhere (8 bytes of SHA-256(groupId))
private fun shortHash64Hex(input: String): String {
    val sha = java.security.MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
    return sha.copyOf(8).joinToString("") { "%02x".format(it) }
}
