package net.socially.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class GroupOption(val id: String, val name: String)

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

    init { loadGroups() }

    fun updateEmail(v: String) { _ui.value = _ui.value.copy(email = v.trim(), error = null) }
    fun updatePassword(v: String) { _ui.value = _ui.value.copy(password = v, error = null) }

    fun toggleGroup(id: String) {
        val sel = _ui.value.selectedGroupIds.toMutableSet()
        if (!sel.add(id)) sel.remove(id)
        _ui.value = _ui.value.copy(selectedGroupIds = sel)
    }

    private fun loadGroups() {
        viewModelScope.launch {
            try {
                _ui.value = _ui.value.copy(groupsLoading = true)
                val snap = db.collection("groups").get().await()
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

    fun signUpAndJoinGroups(onSuccess: (uid: String, groups: List<String>) -> Unit) {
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

                val res = auth.createUserWithEmailAndPassword(email, password).await()
                val uid = res.user?.uid ?: error("No uid after signup")
                val displayName = email.substringBefore('@').ifBlank { "User" }

                val userRef = db.collection("users").document(uid)
                val userData = mapOf(
                    "uid" to uid,
                    "email" to email,
                    "displayName" to displayName,
                    "groups" to selected,
                    "pointsPerGroup" to emptyMap<String, Long>()
                )
                userRef.set(userData, SetOptions.merge()).await()

                _ui.value = _ui.value.copy(isLoading = false)
                onSuccess(uid, selected)
            } catch (e: Exception) {
                val msg = when (e) {
                    is FirebaseAuthUserCollisionException -> "An account already exists for this email."
                    else -> e.message ?: "Sign up failed."
                }
                _ui.value = _ui.value.copy(isLoading = false, error = msg)
            }
        }
    }
}
