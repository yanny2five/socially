package net.socially.ui.leaderboard


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen() {
    val vm = remember { LeaderboardViewModel() }
    var started by remember { mutableStateOf(false) }


    LaunchedEffect(Unit) {
        if (!started) { vm.start(groupIds = listOf(/* inject actual groups if you keep them in prefs */)) ; started = true }
    }


    val ui = vm.ui.collectAsState().value
    Scaffold(topBar = { TopAppBar(title = { Text("Leaderboard") }) }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp)) {
            if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ui.entries) { e ->
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(e.uid.take(8))
                            Text("${e.points}")
                        }
                    }
                }
            }
        }
    }
}