package net.socially.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenLeaderboard: () -> Unit,
    onOpenPeers: () -> Unit,
    onSignOut: () -> Unit,            // ⬅️ new callback
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Proximity Home") },
                actions = {
                    TextButton(onClick = onSignOut) { Text("Sign out") }   // ⬅️ action in the app bar
                }
            )
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Button(onClick = onOpenLeaderboard, modifier = Modifier.fillMaxWidth()) {
                Text("Leaderboard")
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = onOpenPeers, modifier = Modifier.fillMaxWidth()) {
                Text("Current Peers")
            }
        }
    }
}
