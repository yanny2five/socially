package net.socially.ui.leaderboard

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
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

private val nameCache = mutableMapOf<String, String>()

suspend fun resolveDisplayName(key: String): String = withContext(Dispatchers.IO) {
    nameCache[key]?.let { return@withContext it }

    val db = FirebaseFirestore.getInstance()
    var name = key.take(8) // fallback
    try {
        val userDoc = db.collection("users").document(key).get().await()
        if (userDoc.exists()) {
            name = userDoc.getString("displayName") ?: key.take(8)
        } else {
            // 2️⃣ Try userKeyIndex/{hash} → uid → users/{uid}
            val indexDoc = db.collection("userKeyIndex").document(key).get().await()
            val uid = indexDoc.getString("uid")
            if (uid != null) {
                val resolved = db.collection("users").document(uid).get().await()
                name = resolved.getString("displayName") ?: uid.take(8)
            }
        }
    } catch (_: Exception) { }
    nameCache[key] = name
    return@withContext name
}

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
            error = err
            entries = map
            loading = false
        }
    }
}

private suspend fun loadAllGroups(
    db: FirebaseFirestore,
    groupIds: List<String>
): Pair<Map<String, List<LeaderboardEntry>>, String?> = withContext(Dispatchers.IO) {
    val result = mutableMapOf<String, List<LeaderboardEntry>>()
    try {
        val hex8 = Regex("^[0-9a-f]{8}$")

        for (gid in groupIds) {
            val doc = db.collection("groups").document(gid).get().await()
            val pointsMapRaw = (doc.get("points") as? Map<String, Long>) ?: emptyMap()
            val pointsMap = pointsMapRaw.filterKeys { key -> !hex8.matches(key) }

            val entries = mutableListOf<LeaderboardEntry>()
            for ((key, pts) in pointsMap) {
                val name = resolveDisplayName(key)
                entries.add(LeaderboardEntry(name, pts))
            }
            result[gid] = entries
        }
        Pair(result, null)
    } catch (e: Exception) {
        Pair(emptyMap(), e.localizedMessage ?: "Failed to load leaderboard")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(
    navController: NavHostController,
    viewModel: LeaderboardViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
) {
    val groups = viewModel.groups
    val entries = viewModel.entries
    val loading = viewModel.loading
    val error = viewModel.error
    var selectedTab by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) { viewModel.loadGroupsAndEntries() }

    val gradient = Brush.verticalGradient(listOf(Color(0xFFF0F4FF), Color(0xFFC3DAFE)))

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color(0xFF1E3A8A)
                        )
                    }
                },
                title = {
                    Text(
                        "Leaderboard",
                        color = Color(0xFF1E3A8A),
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    IconButton(onClick = { viewModel.refreshLeaderboard() }) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Refresh",
                            tint = Color(0xFF1E3A8A)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        },
        containerColor = Color.Transparent
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .background(gradient)
                .padding(padding)
                .padding(16.dp)
        ) {
            if (loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            }

            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }

            if (groups.isEmpty()) {
                Text("You’re not in any groups yet 💫", color = Color.Gray)
                return@Column
            }

            val groupTabs = groups.map { it.second }
            val groupIds = groups.map { it.first }

            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                edgePadding = 0.dp,
                containerColor = Color.Transparent,
                contentColor = Color(0xFF1E3A8A),
                indicator = { tabPositions ->
                    TabRowDefaults.Indicator(
                        Modifier
                            .tabIndicatorOffset(tabPositions[selectedTab])
                            .height(3.dp),
                        color = Color(0xFF2563EB)
                    )
                }
            ) {
                groupTabs.forEachIndexed { index, name ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(name, color = Color(0xFF1E3A8A)) }
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            val groupId = groupIds.getOrNull(selectedTab)
            val currentEntries = entries[groupId].orEmpty().sortedByDescending { it.points }

            Crossfade(targetState = currentEntries, label = "LeaderboardFade") { list ->
                if (list.isEmpty()) {
                    Text("No leaderboard data for this group yet.", color = Color.Gray)
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(list) { index, e ->
                            val rankColor = when (index) {
                                0 -> Color(0xFFFFD700)
                                1 -> Color(0xFFC0C0C0)
                                2 -> Color(0xFFCD7F32)
                                else -> Color(0xFF1E3A8A)
                            }

                            ElevatedCard(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.elevatedCardColors(
                                    containerColor = Color.White.copy(alpha = 0.92f)
                                ),
                                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "${index + 1}",
                                            color = rankColor,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.titleLarge
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column {
                                            Text(
                                                e.name,
                                                color = Color(0xFF1E3A8A),
                                                fontWeight = FontWeight.SemiBold,
                                                style = MaterialTheme.typography.bodyLarge
                                            )
                                            Text(
                                                "Member",
                                                color = Color.Gray,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                    Text(
                                        "${e.points} pts",
                                        color = Color(0xFF2563EB),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
