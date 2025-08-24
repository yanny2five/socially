package com.socially.proxymity.ui.leaderboard


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp


@Composable
fun LeaderboardScreen() {
    val data = listOf(
        "Alice" to 120,
        "Bob" to 100,
        "Cara" to 80,
    )
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Leaderboard", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(8.dp))
        LazyColumn {
            items(data) { (name, pts) ->
                ListItem(headlineContent = { Text(name) }, supportingContent = { Text("$pts pts") })
                HorizontalDivider()
            }
        }
    }
}