package net.socially.ui.leaderboard


import androidx.lifecycle.ViewModel
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow


class LeaderboardViewModel(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : ViewModel() {
    data class Entry(val uid: String, val points: Long)
    data class UiState(val loading: Boolean = false, val entries: List<Entry> = emptyList(), val error: String? = null)


    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui


    private var reg: ListenerRegistration? = null


    fun start(groupIds: List<String>) {
        reg?.remove(); reg = null
        if (groupIds.isEmpty()) { _ui.value = UiState(entries = emptyList()); return }
        _ui.value = UiState(loading = true)
        val chunks = groupIds.chunked(10)
        val listeners = mutableListOf<ListenerRegistration>()
        chunks.forEach { ids ->
            val q = db.collection("groups").whereIn(FieldPath.documentId(), ids)
            val l = q.addSnapshotListener { snap, err ->
                if (err != null) { _ui.value = UiState(error = err.localizedMessage); return@addSnapshotListener }
                val merged = mutableMapOf<String, Long>()
                for (d in snap?.documents.orEmpty()) {
                    val points = d.get("points") as? Map<*, *> ?: emptyMap<String, Any>()
                    points.forEach { (k, v) ->
                        val uid = k as? String ?: return@forEach
                        val p = when (v) { is Long -> v; is Int -> v.toLong(); is Double -> v.toLong(); else -> 0L }
                        merged[uid] = (merged[uid] ?: 0L) + p
                    }
                }
                val list = merged.entries.map { Entry(it.key, it.value) }.sortedByDescending { it.points }
                _ui.value = UiState(entries = list)
            }
            listeners += l
        }
        reg = ListenerRegistration { listeners.forEach { it.remove() } }
    }


    override fun onCleared() { reg?.remove(); reg = null; super.onCleared() }
}