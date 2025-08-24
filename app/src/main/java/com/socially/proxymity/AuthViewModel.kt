package com.socially.proxymity.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class AuthUiState(
    val email: String = "",
    val password: String = "",
    val isLoading: Boolean = false,
    val error: String? = null
)

class AuthViewModel(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : ViewModel() {

    private val _ui = MutableStateFlow(AuthUiState())
    val ui: StateFlow<AuthUiState> = _ui

    fun updateEmail(value: String) {
        _ui.value = _ui.value.copy(email = value, error = null)
    }

    fun updatePassword(value: String) {
        _ui.value = _ui.value.copy(password = value, error = null)
    }

    fun login(
        onSuccess: (username: String) -> Unit
    ) {
        val email = _ui.value.email.trim()
        val password = _ui.value.password

        if (email.isEmpty() || password.isEmpty()) {
            _ui.value = _ui.value.copy(error = "Please enter email and password.")
            return
        }

        viewModelScope.launch {
            try {
                _ui.value = _ui.value.copy(isLoading = true, error = null)
                val cred = auth.signInWithEmailAndPassword(email, password).await()
                val uid = cred.user?.uid ?: throw IllegalStateException("No UID")

                val snap = db.collection("users").document(uid).get().await()
                val username = snap.getString("username") ?: email
                _ui.value = _ui.value.copy(isLoading = false)
                onSuccess(username)
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(isLoading = false, error = e.message ?: "Login failed.")
            }
        }
    }

    fun sendPasswordReset(onSent: () -> Unit) {
        val email = _ui.value.email.trim()
        if (email.isEmpty()) {
            _ui.value = _ui.value.copy(error = "Enter your email then tap ‘Forgot password’.")
            return
        }
        viewModelScope.launch {
            try {
                auth.sendPasswordResetEmail(email).await()
                onSent()
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(error = e.message ?: "Could not send reset email.")
            }
        }
    }
}
