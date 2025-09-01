package net.socially.ui

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenLeaderboard: () -> Unit,
    onOpenPeers: () -> Unit,
    onSignOut: () -> Unit
) {
    val TAG = "HomeScreen"
    val auth = remember { FirebaseAuth.getInstance() }
    val db = remember { FirebaseFirestore.getInstance() }
    val user = auth.currentUser

    var displayName by remember { mutableStateOf(user?.displayName ?: "") }
    var email by remember { mutableStateOf(user?.email ?: "") }
    var groups by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) } // (id, name)
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    // Load profile from /users/{uid} and groups that contain uid
    LaunchedEffect(user?.uid) {
        val uid = user?.uid ?: return@LaunchedEffect
        loading = true; error = null

        // Profile (Firestore)
        db.collection("users").document(uid).get()
            .addOnSuccessListener { doc ->
                displayName = doc.getString("displayName") ?: displayName
                email = doc.getString("email") ?: email
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Load /users/$uid failed", e)
            }

        // Groups
        db.collection("groups").whereArrayContains("members", uid).get()
            .addOnSuccessListener { snap ->
                groups = snap.documents.map { d ->
                    d.id to (d.getString("name") ?: d.id)
                }.sortedBy { it.second.lowercase() }
                loading = false
            }
            .addOnFailureListener { e ->
                loading = false
                error = e.localizedMessage ?: "Failed to load groups"
            }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Home") })
        }
    ) { padding ->
        Column(Modifier.padding(padding).padding(16.dp)) {

            // Profile card
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(text = if (displayName.isNotBlank()) displayName else "(no display name)",
                        style = MaterialTheme.typography.titleLarge)
                    if (email.isNotBlank()) {
                        Text(text = email, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        text = "UID: ${user?.uid ?: "-"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // Groups section
            Text("Your groups", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                groups.isEmpty() -> Text("You’re not in any groups yet.")
                else -> {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(groups, key = { it.first }) { (id, name) ->
                            ElevatedCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(name, style = MaterialTheme.typography.bodyLarge)
                                    Text(id, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Navigation actions
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(onClick = onOpenPeers, modifier = Modifier.weight(1f)) {
                    Text("Current Peers")
                }
                Button(onClick = onOpenLeaderboard, modifier = Modifier.weight(1f)) {
                    Text("Leaderboard")
                }
            }

            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) { Text("Sign out") }
        }
    }
}
