package com.socially.proxymity.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class GroupOption(
    val id: String,
    val name: String
)

data class SignupUiState(
    val email: String = "",
    val password: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
    val groupsLoading: Boolean = true,
    val groups: List<GroupOption> = emptyList(),
    val selectedGroupIds: Set<String> = emptySet()
)

class SignupViewModel(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : ViewModel() {

    private val _ui = MutableStateFlow(SignupUiState())
    val ui: StateFlow<SignupUiState> = _ui

    init {
        loadGroups()
    }

    fun updateEmail(v: String) { _ui.value = _ui.value.copy(email = v.trim(), error = null) }
    fun updatePassword(v: String) { _ui.value = _ui.value.copy(password = v, error = null) }

    fun toggleGroup(id: String) {
        val sel = _ui.value.selectedGroupIds.toMutableSet()
        if (!sel.add(id)) sel.remove(id)
        _ui.value = _ui.value.copy(selectedGroupIds = sel)
    }

    // SignupViewModel.kt
    private fun loadGroups() {
        viewModelScope.launch {
            try {
                _ui.value = _ui.value.copy(groupsLoading = true)
                val snap = db.collection("groups").get().await()   // public read works now
                val list = snap.documents.map { d ->
                    GroupOption(id = d.id, name = d.getString("name") ?: d.id)
                }
                _ui.value = _ui.value.copy(groups = list, groupsLoading = false)
            } catch (e: Exception) {
                android.util.Log.e("SignupVM", "Failed to load groups", e)
                _ui.value = _ui.value.copy(groupsLoading = false, error = e.message ?: "Failed to load groups.")
            }
        }
    }

    fun reloadGroups() = loadGroups()

    // SignupViewModel.kt
    fun signUpAndJoinGroups(onSuccess: () -> Unit) {
        val email = _ui.value.email.trim()
        val password = _ui.value.password
        val selected = _ui.value.selectedGroupIds.toList()

        if (email.isEmpty() || password.isEmpty()) {
            _ui.value = _ui.value.copy(error = "Please enter email and password.")
            return
        }
        if (selected.isEmpty()) {
            _ui.value = _ui.value.copy(error = "Select at least one group.")
            return
        }

        viewModelScope.launch {
            try {
                _ui.value = _ui.value.copy(isLoading = true, error = null)

                // 1) Create account
                val res = auth.createUserWithEmailAndPassword(email, password).await()
                val uid = res.user?.uid ?: throw IllegalStateException("No uid after signup")

                // 2) Create/merge the user document with chosen groups
                val username = email.substringBefore('@', email)
                val userRef = db.collection("users").document(uid)

                val userData = mapOf(
                    "uid" to uid,
                    "username" to username,
                    "groups" to selected,
                    // pointsPerGroup unchanged (server increments via Cloud Function)
                    "pointsPerGroup" to emptyMap<String, Long>()
                )

                db.runTransaction { trx ->
                    trx.set(userRef, userData, com.google.firebase.firestore.SetOptions.merge())
                    null
                }.await()

                // OPTIONAL (dev-only): also add user into each group's 'members' array
                // Requires relaxing the 'groups update' rule (see DEV-ONLY comment above).
                /*
                val batch = db.batch()
                selected.forEach { gid ->
                  val gref = db.collection("groups").document(gid)
                  batch.update(gref, "members", FieldValue.arrayUnion(uid))
                }
                batch.commit().await()
                */

                _ui.value = _ui.value.copy(isLoading = false)
                onSuccess()
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(isLoading = false, error = e.message ?: "Sign up failed.")
            }
        }
    }
}
