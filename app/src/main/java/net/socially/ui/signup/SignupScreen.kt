package net.socially.ui.signup

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

data class GroupOption(val id: String, val name: String)

@Composable
fun SignupScreen(
    onSignedUp: (uid: String, groups: List<String>) -> Unit,
    onCancel: () -> Unit,
) {
    val TAG = "SignupScreen"

    // form state
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayNameText by remember { mutableStateOf("") }

    // groups state
    var groupsLoading by remember { mutableStateOf(true) }
    var groups by remember { mutableStateOf<List<GroupOption>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    fun loadGroups() {
        groupsLoading = true
        error = null
        FirebaseFirestore.getInstance()
            .collection("groups")
            .limit(200)
            .get()
            .addOnSuccessListener { snap ->
                groups = snap.documents.map { d ->
                    GroupOption(
                        id = d.id,
                        name = (d.getString("name") ?: d.id)
                    )
                }.sortedBy { it.name.lowercase() }
                groupsLoading = false
                Log.d(TAG, "Loaded ${groups.size} groups")
            }
            .addOnFailureListener { e ->
                groupsLoading = false
                error = e.localizedMessage ?: "Failed to load groups"
                Log.w(TAG, "Groups load failed", e)
            }
    }

    LaunchedEffect(Unit) { loadGroups() }

    Column(Modifier.padding(24.dp)) {
        Text("Create account", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = displayNameText,
            onValueChange = { displayNameText = it },
            label = { Text("Display name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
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
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(16.dp))
        Text("Pick groups", style = MaterialTheme.typography.titleMedium)

        when {
            groupsLoading -> {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            groups.isEmpty() -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    error ?: "No groups found. Add some groups in Firestore.",
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { loadGroups() }) { Text("Retry") }
            }
            else -> {
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .weight(1f, fill = true)
                        .fillMaxWidth()
                ) {
                    items(groups, key = { it.id }) { g ->
                        val checked = g.id in selected
                        ListItem(
                            headlineContent = { Text(g.name) },
                            supportingContent = { Text(g.id) },
                            trailingContent = {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        selected = if (checked) selected - g.id else selected + g.id
                                    }
                                )
                            }
                        )
                        Divider()
                    }
                }
            }
        }

        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error ?: "", color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    if (selected.isEmpty()) {
                        error = "Please pick at least one group."
                        return@Button
                    }
                    loading = true; error = null

                    val auth = FirebaseAuth.getInstance()
                    auth.createUserWithEmailAndPassword(email.trim(), password)
                        .addOnCompleteListener { task ->
                            if (!task.isSuccessful) {
                                loading = false
                                error = task.exception?.localizedMessage ?: "Signup failed"
                                return@addOnCompleteListener
                            }
                            val user = auth.currentUser!!
                            val displayNameFinal =
                                if (displayNameText.isNotBlank()) displayNameText
                                else user.displayName ?: email.substringBefore('@')

                            // 1) Update Firebase Auth profile displayName
                            val updates = UserProfileChangeRequest.Builder()
                                .setDisplayName(displayNameFinal)
                                .build()

                            user.updateProfile(updates).addOnCompleteListener {
                                val uid = user.uid
                                val db = FirebaseFirestore.getInstance()

                                // 2) Write /users/{uid}   ✅ (not /profiles)
                                val profile = mapOf(
                                    "displayName" to displayNameFinal,
                                    "email" to user.email,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                                val usersWrite = db.collection("users")
                                    .document(uid)
                                    .set(profile, SetOptions.merge())

                                // 3) Add the user to each selected group (arrayUnion)
                                val groupWrites = selected.map { gid ->
                                    db.collection("groups").document(gid)
                                        .update("members", FieldValue.arrayUnion(uid))
                                }

                                // 4) Wait for all writes
                                Tasks.whenAllComplete(listOf(usersWrite) + groupWrites)
                                    .addOnCompleteListener { all ->
                                        loading = false
                                        val failures = all.result?.filter { !it.isSuccessful }.orEmpty()
                                        if (failures.isNotEmpty()) {
                                            val firstErr = failures.first().exception
                                            error = firstErr?.localizedMessage
                                                ?: "Joined some groups, but failed others."
                                            Log.w(TAG, "Post-signup writes had failures: ${failures.size}", firstErr)
                                        } else {
                                            onSignedUp(uid, selected.toList())
                                        }
                                    }
                            }
                        }
                },
                enabled = !loading && selected.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                if (loading) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text("Create account & join groups")
            }

            TextButton(
                onClick = onCancel,
                enabled = !loading,
                modifier = Modifier.align(Alignment.CenterVertically)
            ) {
                Text("Cancel")
            }
        }
    }
}
