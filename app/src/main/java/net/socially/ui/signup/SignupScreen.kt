package net.socially.ui.signup

import android.util.Log
import androidx.compose.foundation.layout.*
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

@Composable
fun SignupScreen(
    onSignedUp: (uid: String, groups: List<String>) -> Unit,
    onCancel: () -> Unit,
) {
    val TAG = "SignupScreen"
    val auth = FirebaseAuth.getInstance()
    val db = FirebaseFirestore.getInstance()

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }

    var groupCode by remember { mutableStateOf("") }
    var newGroupName by remember { mutableStateOf("") }
    var createMode by remember { mutableStateOf(false) }

    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun createGroup(name: String, uid: String): String {
        val ref = db.collection("groups").document()
        val data = mapOf(
            "name" to name.trim(),
            "members" to listOf(uid),
            "points" to mapOf(uid to 0L),
            "createdAt" to FieldValue.serverTimestamp()
        )
        ref.set(data)
        return ref.id
    }

    fun joinGroup(gid: String, uid: String) =
        db.collection("groups").document(gid)
            .update("members", FieldValue.arrayUnion(uid))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Top
    ) {
        Text("Create account", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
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

        Spacer(Modifier.height(24.dp))
        Text("Group setup", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = !createMode, onClick = { createMode = false })
            Text("Join existing group")
            Spacer(Modifier.width(16.dp))
            RadioButton(selected = createMode, onClick = { createMode = true })
            Text("Create new group")
        }

        Spacer(Modifier.height(12.dp))

        if (createMode) {
            OutlinedTextField(
                value = newGroupName,
                onValueChange = { newGroupName = it },
                label = { Text("New group name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            OutlinedTextField(
                value = groupCode,
                onValueChange = { groupCode = it },
                label = { Text("Enter group code (ID)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error!!, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(20.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = {
                    if (!createMode && groupCode.isBlank()) {
                        error = "Enter a group code or create a group."
                        return@Button
                    }
                    if (createMode && newGroupName.isBlank()) {
                        error = "Enter a group name."
                        return@Button
                    }

                    loading = true
                    error = null

                    auth.createUserWithEmailAndPassword(email.trim(), password)
                        .addOnCompleteListener { task ->
                            if (!task.isSuccessful) {
                                loading = false
                                error = task.exception?.localizedMessage ?: "Signup failed"
                                return@addOnCompleteListener
                            }

                            val user = auth.currentUser!!
                            val display = if (displayName.isNotBlank()) displayName
                            else email.substringBefore("@")

                            val profileUpdate = UserProfileChangeRequest.Builder()
                                .setDisplayName(display)
                                .build()
                            user.updateProfile(profileUpdate)

                            val uid = user.uid
                            val profileData = mapOf(
                                "displayName" to display,
                                "email" to user.email,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )

                            val userWrite = db.collection("users")
                                .document(uid)
                                .set(profileData, SetOptions.merge())

                            userWrite.addOnSuccessListener {
                                if (createMode) {
                                    val gid = createGroup(newGroupName, uid)
                                    loading = false
                                    onSignedUp(uid, listOf(gid))
                                } else {
                                    joinGroup(groupCode.trim(), uid)
                                        .addOnSuccessListener {
                                            loading = false
                                            onSignedUp(uid, listOf(groupCode.trim()))
                                        }
                                        .addOnFailureListener { e ->
                                            loading = false
                                            error = e.localizedMessage ?: "Join failed"
                                        }
                                }
                            }
                        }
                },
                enabled = !loading,
                modifier = Modifier.weight(1f)
            ) {
                if (loading) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text("Create Account")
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

