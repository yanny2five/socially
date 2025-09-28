package net.socially.ui.login

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.launch
import net.socially.data.UserPrefs

@Composable
fun LoginScreen(
    onLoginSuccess: (uid: String, groups: List<String>) -> Unit,
    onNavigateToSignup: () -> Unit,
) {
    val TAG = "LoginScreen"
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current   // ✅ Need context for UserPrefs
    val db = remember { FirebaseFirestore.getInstance() }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    Column(Modifier.padding(24.dp)) {
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))

        if (loading) {
            CircularProgressIndicator()
        } else {
            Button(onClick = {
                loading = true; error = null
                val auth = FirebaseAuth.getInstance()
                auth.signInWithEmailAndPassword(email.trim(), password)
                    .addOnCompleteListener { task ->
                        if (!task.isSuccessful) {
                            loading = false
                            error = task.exception?.localizedMessage ?: "Login failed"
                            return@addOnCompleteListener
                        }

                        val user = auth.currentUser!!
                        val uid = user.uid
                        // ✅ Correct call with context + email
                        scope.launch { UserPrefs.setLastEmail(ctx, email.trim()) }

                        val displayName = user.displayName ?: email.substringBefore('@')
                        val profile = mapOf(
                            "displayName" to displayName,
                            "email" to (user.email ?: email.trim()),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        db.collection("users").document(uid)
                            .set(profile, SetOptions.merge())
                            .addOnFailureListener { e -> Log.w(TAG, "users upsert failed (continuing)", e) }
                            .addOnCompleteListener {
                                db.collection("groups").whereArrayContains("members", uid).get()
                                    .addOnSuccessListener { snap ->
                                        loading = false
                                        val groups = snap.documents.map { it.id }
                                        onLoginSuccess(uid, groups)
                                    }
                                    .addOnFailureListener { e ->
                                        loading = false
                                        error = e.localizedMessage ?: "Failed to load groups"
                                    }
                            }
                    }
            }) { Text("Sign in") }
        }

        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onNavigateToSignup) { Text("Create an account") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
