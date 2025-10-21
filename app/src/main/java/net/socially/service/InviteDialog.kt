package net.socially.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InviteDialog(
    groupId: String,
    groupName: String,
    onDismiss: () -> Unit
) {
    val db = remember { FirebaseFirestore.getInstance() }
    val auth = remember { FirebaseAuth.getInstance() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val user = auth.currentUser ?: return
    var toUid by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Invite to $groupName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = toUid,
                    onValueChange = { toUid = it },
                    label = { Text("Enter recipient name or UID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "You can enter either your friend’s display name or their UID (from their profile).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val input = toUid.trim()
                    if (input.isBlank()) {
                        Toast.makeText(context, "Enter a name or UID", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }

                    loading = true
                    scope.launch {
                        try {
                            val usersRef = db.collection("users")
                            var targetUid: String? = null

                            // Try direct UID first
                            val directDoc = usersRef.document(input).get().await()
                            if (directDoc.exists()) {
                                targetUid = input
                            } else {
                                // Fallback to name search
                                val querySnap = usersRef.whereEqualTo("displayName", input).get().await()
                                if (!querySnap.isEmpty) {
                                    targetUid = querySnap.documents.first().id
                                }
                            }

                            if (targetUid == null) {
                                Toast.makeText(context, "User not found", Toast.LENGTH_LONG).show()
                                loading = false
                                return@launch
                            }

                            val invite = mapOf(
                                "fromUid" to user.uid,
                                "fromName" to (user.displayName ?: user.email ?: "Unknown"),
                                "toUid" to targetUid,
                                "groupId" to groupId,
                                "groupName" to groupName,
                                "status" to "pending",
                                "createdAt" to Timestamp.now()
                            )

                            db.collection("invites").add(invite)
                                .addOnSuccessListener {
                                    Toast.makeText(context, "Invite sent!", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                }
                                .addOnFailureListener { e ->
                                    Toast.makeText(context, "Failed: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                                }
                                .addOnCompleteListener { loading = false }

                        } catch (e: Exception) {
                            Toast.makeText(context, "Error: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                            loading = false
                        }
                    }
                }
            ) {
                if (loading)
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                else
                    Text("Send")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
