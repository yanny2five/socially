package net.socially.ui.login

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.launch
import net.socially.data.UserPrefs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    onLoginSuccess: (uid: String, groups: List<String>) -> Unit,
    onNavigateToSignup: () -> Unit,
) {
    val auth = FirebaseAuth.getInstance()
    val db = FirebaseFirestore.getInstance()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    val gradient = Brush.verticalGradient(
        listOf(Color(0xFFF0F4FF), Color(0xFFC3DAFE))
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(gradient)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.9f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Welcome Back",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1E3A8A)
                )
                Spacer(Modifier.height(16.dp))

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(24.dp))

                if (error != null) {
                    Text(error!!, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                }

                Button(
                    onClick = {
                        loading = true
                        error = null
                        auth.signInWithEmailAndPassword(email.trim(), password)
                            .addOnCompleteListener { task ->
                                if (!task.isSuccessful) {
                                    loading = false
                                    error = task.exception?.localizedMessage ?: "Login failed"
                                    return@addOnCompleteListener
                                }

                                val user = auth.currentUser!!
                                val uid = user.uid
                                scope.launch { UserPrefs.setLastEmail(ctx, email.trim()) }

                                val displayName = user.displayName ?: email.substringBefore('@')
                                val profile = mapOf(
                                    "displayName" to displayName,
                                    "email" to (user.email ?: email.trim()),
                                    "photoUrl" to (user.photoUrl?.toString() ?: ""),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )

                                val userDoc = db.collection("users").document(uid)
                                userDoc.get().addOnSuccessListener { snap ->
                                    if (!snap.exists()) {
                                        userDoc.set(profile)
                                    } else {
                                        userDoc.set(profile, SetOptions.merge())
                                    }

                                    db.collection("groups")
                                        .whereArrayContains("members", uid)
                                        .get()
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
                    },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF93C5FD))
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                            color = Color(0xFF1E3A8A)
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("Sign In", color = Color(0xFF1E3A8A))
                }

                Spacer(Modifier.height(12.dp))

                TextButton(onClick = onNavigateToSignup) {
                    Text("Create an account", color = Color(0xFF1E3A8A))
                }
            }
        }
    }
}
