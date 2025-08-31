package net.socially.ui.leaderboard

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Firestore model assumptions:
 * users/{uid} = { email, username?, groups: [groupId...] }        // private (self-readable)
 * profiles/{uid} = { displayName, photoUrl? }                     // public read
 * groups/{groupId} = {
 *   name: String,
 *   members: [uid...],
 *   points: { "<uid>": Long, ... }   // uid -> points
 * }
 */
class LeaderboardViewModel(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : ViewModel() {

    data class Row(val uid: String, val name: String, val points: Long)
    data class UiState(
        val loading: Boolean = true,
        val title: String = "Leaderboard",
        val rows: List<Row> = emptyList(),
        val error: String? = null
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    private var groupListener: ListenerRegistration? = null

    fun start() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val uid = auth.currentUser?.uid
                if (uid == null) {
                    _ui.value = UiState(loading = false, error = "Not signed in")
                    return@launch
                }

                // 1) Load current user to find their groups (self-readable)
                val userSnap = db.collection("users").document(uid).get().await()
                val groups = (userSnap.get("groups") as? List<*>)?.filterIsInstance<String>().orEmpty()
                if (groups.isEmpty()) {
                    _ui.value = UiState(loading = false, error = "You are not in any group yet.")
                    return@launch
                }

                // For now pick the first group; tweak to let the user choose if you want.
                val groupId = groups.first()

                // 2) Attach a realtime listener to that group (groups are public read)
                listenToGroup(groupId)

            } catch (t: Throwable) {
                Log.e("LeaderboardVM", "start() failed", t)
                _ui.value = UiState(loading = false, error = t.message ?: "Failed to load leaderboard")
            }
        }
    }

    private fun listenToGroup(groupId: String) {
        groupListener?.remove()
        _ui.value = _ui.value.copy(loading = true, error = null)

        val ref = db.collection("groups").document(groupId)
        groupListener = ref.addSnapshotListener { snap, err ->
            if (err != null) {
                _ui.value = _ui.value.copy(loading = false, error = err.message ?: "Group listen failed")
                return@addSnapshotListener
            }
            if (snap == null || !snap.exists()) {
                _ui.value = _ui.value.copy(loading = false, error = "Group not found")
                return@addSnapshotListener
            }

            val title = snap.getString("name") ?: "Leaderboard"

            // points map: uid -> Long
            val raw = snap.get("points") as? Map<*, *>
            val points: Map<String, Long> = raw
                ?.mapNotNull { (k, v) ->
                    val id = k as? String ?: return@mapNotNull null
                    val p = when (v) {
                        is Long -> v
                        is Number -> v.toLong()
                        else -> 0L
                    }
                    id to p
                }
                ?.toMap()
                ?: emptyMap()

            if (points.isEmpty()) {
                _ui.value = UiState(loading = false, title = title, rows = emptyList(), error = null)
                return@addSnapshotListener
            }

            // Resolve names for all UIDs in the points map from /profiles (public)
            viewModelScope.launch(Dispatchers.IO) {
                val names = try {
                    fetchDisplayNamesFromProfiles(points.keys.toList())
                } catch (t: Throwable) {
                    Log.w("LeaderboardVM", "Name lookup failed, showing UIDs", t)
                    emptyMap()
                }

                val rows = points.entries
                    .map { (uid, pts) -> Row(uid, names[uid] ?: uid.take(7), pts) }
                    .sortedByDescending { it.points }

                _ui.value = UiState(loading = false, title = title, rows = rows, error = null)
            }
        }
    }

    /**
     * Fetch public display names from /profiles (readable by anyone).
     * Uses batched whereIn (<=10 per batch).
     */
    private suspend fun fetchDisplayNamesFromProfiles(uids: List<String>): Map<String, String> {
        if (uids.isEmpty()) return emptyMap()
        val chunks = uids.chunked(10)
        val out = mutableMapOf<String, String>()
        for (chunk in chunks) {
            val qs = db.collection("profiles")
                .whereIn(FieldPath.documentId(), chunk)
                .get()
                .await()

            for (doc in qs.documents) {
                val id = doc.id
                val name = doc.getString("displayName")
                out[id] = name?.takeIf { it.isNotBlank() } ?: id
            }
        }
        return out
    }

    override fun onCleared() {
        super.onCleared()
        groupListener?.remove()
        groupListener = null
    }
}
