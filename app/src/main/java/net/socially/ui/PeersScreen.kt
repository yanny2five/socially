package net.socially.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.socially.data.ProximityStore
import java.util.concurrent.TimeUnit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.automirrored.filled.ArrowBack

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeersScreen(onBack: () -> Unit) {
    val peers by ProximityStore.peersLive.collectAsState()
    val totals by ProximityStore.peerTotals.collectAsState()

    val rows by remember(peers, totals) {
        derivedStateOf {
            val totalsMap = totals.associateBy { it.key }
            peers.map { p ->
                val t = totalsMap[p.key]
                PeerRow(
                    uid = p.uid ?: "resolving…",
                    groupId = p.groupId ?: "resolving…",
                    rssi = p.rssiEma,
                    elapsed = t?.totalMillis ?: 0L
                )
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Current Peers") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { pad ->
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("No peers yet.")
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(pad)) {
                items(rows) { r ->
                    ListItem(
                        headlineContent = { Text(r.uid) },
                        supportingContent = { Text("Group: ${r.groupId} • Time: ${formatMillis(r.elapsed)}") },
                        trailingContent = { Text("RSSI ${r.rssi}") }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

private data class PeerRow(
    val uid: String,
    val groupId: String,
    val rssi: Int,
    val elapsed: Long
)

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
