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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class LeaderboardEntry(
    val name: String,
    val points: Long
)

// ---------------------------------------------------------------------------
// 🔹 Global name cache + helper that resolves BLE hash → uid → displayName
// ---------------------------------------------------------------------------
private val nameCache = mutableMapOf<String, String>()

suspend fun resolveDisplayName(key: String): String = withContext(Dispatchers.IO) {
    nameCache[key]?.let { return@withContext it }

    val db = FirebaseFirestore.getInstance()
    var name: String? = null
    try {
        // 1️⃣ Try userKeyIndex first (hash → uid)
        val indexDoc = db.collection("userKeyIndex").document(key).get().await()
        val uid = indexDoc.getString("uid")

        // 2️⃣ If it resolves, use that uid to fetch displayName
        if (uid != null) {
            val userDoc = db.collection("users").document(uid).get().await()
            name = userDoc.getString("displayName") ?: uid.take(8)
        } else {
            // 3️⃣ Otherwise treat key as uid directly
            val userDoc = db.collection("users").document(key).get().await()
            name = userDoc.getString("displayName") ?: key.take(8)
        }
    } catch (e: Exception) {
        name = key.take(8)
    }

    nameCache[key] = name!!
    return@withContext name!!
}

// ---------------------------------------------------------------------------
// 🔹 ViewModel for Leaderboard
// ---------------------------------------------------------------------------
class LeaderboardViewModel : ViewModel() {
    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()

    var groups by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set

    var entries by mutableStateOf<Map<String, List<LeaderboardEntry>>>(emptyMap())
        private set

    var loading by mutableStateOf(true)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    fun loadGroupsAndEntries() {
        val user = auth.currentUser ?: return
        db.collection("groups")
            .whereArrayContains("members", user.uid)
            .addSnapshotListener { snap, e ->
                if (e != null) {
                    error = e.localizedMessage ?: "Failed to load groups"
                    return@addSnapshotListener
                }
                groups = snap?.documents?.map {
                    it.id to (it.getString("name") ?: it.id)
                } ?: emptyList()

                if (groups.isEmpty()) {
                    entries = emptyMap()
                    loading = false
                } else {
                    refreshLeaderboard()
                }
            }
    }

    fun refreshLeaderboard() {
        viewModelScope.launch {
            loading = true
            val (map, err) = loadAllGroups(db, groups.map { it.first })
            if (err != null) error = err else error = null
            entries = map
            loading = false
        }
    }
}

// ---------------------------------------------------------------------------
// 🔹 Load leaderboard data for all groups (suspend-friendly)
// ---------------------------------------------------------------------------
private suspend fun loadAllGroups(
    db: FirebaseFirestore,
    groupIds: List<String>
): Pair<Map<String, List<LeaderboardEntry>>, String?> = withContext(Dispatchers.IO) {
    val result = mutableMapOf<String, List<LeaderboardEntry>>()

    try {
        for (gid in groupIds) {
            val doc = db.collection("groups").document(gid).get().await()
            // Filter out BLE hash keys (short hex IDs like f6e6fc88)
            val pointsMap = (doc.get("points") as? Map<String, Long> ?: emptyMap())
                .filterKeys { key ->
                    // Keep only real Firebase UIDs (longer, mixed-case)
                    key.length > 12 && key.any { it.isUpperCase() }
                }

            val entries = mutableListOf<LeaderboardEntry>()
            for ((key, pts) in pointsMap) {
                val name = resolveDisplayName(key)
                entries.add(LeaderboardEntry(name, pts))
            }

            result[gid] = entries
        }
        return@withContext Pair(result, null)
    } catch (e: Exception) {
        return@withContext Pair(emptyMap(), e.localizedMessage ?: "Failed to load groups")
    }
}

// ---------------------------------------------------------------------------
// 🔹 Composable UI
// ---------------------------------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(viewModel: LeaderboardViewModel = androidx.lifecycle.viewmodel.compose.viewModel()) {
    val groups = viewModel.groups
    val entries = viewModel.entries
    val loading = viewModel.loading
    val error = viewModel.error
    var selectedTab by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        viewModel.loadGroupsAndEntries()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Leaderboard") },
                actions = {
                    IconButton(onClick = { viewModel.refreshLeaderboard() }) {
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
            if (loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            }

            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }

            if (groups.isEmpty()) {
                Text("You’re not in any groups right now.")
                return@Column
            }

            val groupTabs = groups.map { it.second }
            val groupIds = groups.map { it.first }

            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                edgePadding = 0.dp
            ) {
                groupTabs.forEachIndexed { index, name ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(name) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            val groupId = groupIds.getOrNull(selectedTab)
            val currentEntries = entries[groupId].orEmpty().sortedByDescending { it.points }

            if (currentEntries.isEmpty()) {
                Text("No leaderboard data for this group yet.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(currentEntries) { e ->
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

// ---------------------------------------------------------------------------
// 🔹 Short fallback for IDs
// ---------------------------------------------------------------------------
private fun shortUid(uid: String) =
    if (uid.length > 10) uid.take(6) + "…" + uid.takeLast(4) else uid
