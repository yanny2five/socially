package net.socially.ui.leaderboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen() {
    val vm = remember { LeaderboardViewModel() }
    var started by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user != null && !started) {
            // Load all groups the user might belong to
            vm.start(groupIds = listOf("groupA", "ee1b2f5d9d506169", "23853547d47ce08c", "48f88b0e48d607c3"))
            started = true
        }
    }

    val ui = vm.ui.collectAsState().value

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Leaderboard") },
                actions = {
                    IconButton(onClick = {
                        val user = FirebaseAuth.getInstance().currentUser
                        if (user != null) {
                            vm.start(groupIds = listOf("groupA", "ee1b2f5d9d506169", "23853547d47ce08c", "48f88b0e48d607c3"))
                        }
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh leaderboard")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(16.dp)
        ) {
            if (ui.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            }

            ui.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }

            val entries = ui.entries.sortedByDescending { it.points }

            if (entries.isEmpty()) {
                Text("No leaderboard data yet.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(entries) { e ->
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier
                                    .padding(16.dp)
                                    .fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(e.name, style = MaterialTheme.typography.bodyLarge)
                                Text("${e.points} pts", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}
