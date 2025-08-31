package net.socially.ui.leaderboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await
import net.socially.data.ProximityStore
import java.util.concurrent.TimeUnit
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(onBack: (() -> Unit)? = null) {
    val db = remember { FirebaseFirestore.getInstance() }
    val auth = remember { FirebaseAuth.getInstance() }

    var groups by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedGroup by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }

    // Load current user's group IDs
    LaunchedEffect(Unit) {
        val uid = auth.currentUser?.uid
        if (uid != null) {
            val snap = db.collection("users").document(uid).get().await()
            val raw = (snap.get("groups") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
            groups = raw.distinct()
            if (selectedGroup == null) selectedGroup = groups.firstOrNull()
        }
    }

    // Hook totals flow only when a group is selected
    val totalsFlow: Flow<List<ProximityStore.PeerTotal>>? = remember(selectedGroup) {
        selectedGroup?.let { ProximityStore.totalsForGroup(it) }
    }
    val totals by (totalsFlow?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Leaderboard") },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }                        }
                    }
                }
            )
        }
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(16.dp)
        ) {

            // Group picker (plain DropdownMenu for wide compatibility)
            if (groups.isNotEmpty()) {
                Box {
                    OutlinedButton(
                        onClick = { expanded = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(selectedGroup ?: "Select group") }

                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        groups.forEach { g ->
                            DropdownMenuItem(
                                text = { Text(g) },
                                onClick = {
                                    selectedGroup = g
                                    expanded = false
                                }
                            )
                        }
                    }
                }
            } else {
                Text("No groups. Add groups to your account to view a leaderboard.")
            }

            Spacer(Modifier.height(16.dp))

            // List
            when {
                selectedGroup == null -> Text("Pick a group to view its leaderboard.")
                totals.isEmpty() -> Text("No time recorded yet for $selectedGroup.")
                else -> {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(totals) { item ->
                            ListItem(
                                headlineContent = { Text(item.uid ?: "resolving…") },
                                supportingContent = {
                                    Text(
                                        "Group: ${item.groupId ?: "resolving…"} • " +
                                                "Time: ${formatMillis(item.totalMillis)}"
                                    )
                                }
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

private fun formatMillis(ms: Long): String {
    val h = TimeUnit.MILLISECONDS.toHours(ms)
    val m = TimeUnit.MILLISECONDS.toMinutes(ms) % 60
    val s = TimeUnit.MILLISECONDS.toSeconds(ms) % 60
    return when {
        h > 0 -> "%dh %02dm".format(h, m)
        m > 0 -> "%dm %02ds".format(m, s)
        else -> "${s}s"
    }
}
