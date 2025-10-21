package net.socially.ui

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import net.socially.service.InviteManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenLeaderboard: () -> Unit,
    onOpenPeers: () -> Unit,
    onSignOut: () -> Unit
) {
    val auth = remember { FirebaseAuth.getInstance() }
    val db = remember { FirebaseFirestore.getInstance() }
    val user = auth.currentUser ?: return
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()

    var displayName by remember { mutableStateOf(user.displayName ?: "") }
    var email by remember { mutableStateOf(user.email ?: "") }
    var groups by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var invites by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }

    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var showInviteDialogForGroup by remember { mutableStateOf<Pair<String, String>?>(null) }

    var newGroupName by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var leavingGroupId by remember { mutableStateOf<String?>(null) }
    var confirmLeaveId by remember { mutableStateOf<String?>(null) }

    // 🔹 Live listeners for user’s groups and each group’s members/points
    LaunchedEffect(user.uid) {
        db.collection("groups")
            .whereArrayContains("members", user.uid)
            .addSnapshotListener { snap, e ->
                if (e != null) {
                    error = e.localizedMessage ?: "Failed to load groups"
                    return@addSnapshotListener
                }

                val newGroups = snap?.documents?.map { it.id to (it.getString("name") ?: it.id) } ?: emptyList()
                groups = newGroups
                loading = false

                // Attach per-group listener for live updates
                newGroups.forEach { (gid, _) ->
                    db.collection("groups").document(gid)
                        .addSnapshotListener { doc, err ->
                            if (err != null) {
                                Log.w("HomeScreen", "Group update failed for $gid: ${err.message}")
                                return@addSnapshotListener
                            }
                            if (doc != null && doc.exists()) {
                                val updatedName = doc.getString("name") ?: gid
                                groups = groups.map { (id, name) ->
                                    if (id == gid) id to updatedName else id to name
                                }
                            }
                        }
                }
            }

        // Delay ensures invites listener attaches after Firestore indexes settle
        delay(1000)

        db.collection("invites")
            .whereEqualTo("toUid", user.uid)
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snap, e ->
                if (e != null) {
                    Log.e("HomeScreen", "Invite listener error", e)
                    return@addSnapshotListener
                }

                invites = snap?.documents?.map { d ->
                    val base = d.data ?: emptyMap()
                    base + mapOf("id" to d.id)
                } ?: emptyList()
                Log.d("HomeScreen", "Loaded invites: ${invites.size}")
            }
    }

    // 🔹 Create group
    fun createGroup() {
        val name = newGroupName.trim()
        if (name.isEmpty()) return
        val doc = db.collection("groups").document()
        val data = mapOf(
            "name" to name,
            "members" to listOf(user.uid),
            "points" to mapOf(user.uid to 0L),
            "createdAt" to FieldValue.serverTimestamp()
        )
        doc.set(data)
            .addOnSuccessListener {
                Toast.makeText(context, "Group created! ID: ${doc.id}", Toast.LENGTH_LONG).show()
                showCreateDialog = false
                newGroupName = ""
            }
            .addOnFailureListener { e ->
                error = e.localizedMessage ?: "Failed to create group"
            }
    }

    // 🔹 Leave group (also remove points entry)
    fun leaveGroup(groupId: String) {
        val uid = user.uid
        db.collection("groups").document(groupId)
            .update(
                mapOf(
                    "members" to FieldValue.arrayRemove(uid),
                    "points.$uid" to FieldValue.delete()
                )
            )
            .addOnSuccessListener {
                Toast.makeText(context, "Left group successfully", Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                Toast.makeText(context, "Failed to leave group: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            }
    }

    // 🔹 Join group
    fun joinGroup() {
        val gid = joinCode.trim()
        if (gid.isEmpty()) {
            Toast.makeText(context, "Please enter a group ID.", Toast.LENGTH_SHORT).show()
            return
        }
        val ref = db.collection("groups").document(gid)
        ref.get().addOnSuccessListener { doc ->
            if (!doc.exists()) {
                Toast.makeText(context, "Group not found.", Toast.LENGTH_SHORT).show()
                return@addOnSuccessListener
            }
            val members = (doc.get("members") as? List<String>)?.toMutableList() ?: mutableListOf()
            if (members.contains(user.uid)) {
                Toast.makeText(context, "You’re already in this group!", Toast.LENGTH_SHORT).show()
                return@addOnSuccessListener
            }
            ref.update("members", FieldValue.arrayUnion(user.uid))
                .addOnSuccessListener {
                    ref.update("points.${user.uid}", FieldValue.increment(0))
                    Toast.makeText(context, "Joined group!", Toast.LENGTH_SHORT).show()
                    showJoinDialog = false
                    joinCode = ""
                }
        }
    }

    // 🔹 Accept invite
    suspend fun acceptInvite(invite: Map<String, Any>) {
        val gid = invite["groupId"] as? String ?: return
        val inviteId = invite["id"] as? String ?: return
        InviteManager.acceptInvite(inviteId, gid, user.uid)
        db.collection("groups").document(gid)
            .update("points.${user.uid}", FieldValue.increment(0))
            .await()
    }

    // 🔹 Decline invite
    suspend fun declineInvite(invite: Map<String, Any>) {
        val inviteId = invite["id"] as? String ?: return
        InviteManager.declineInvite(inviteId)
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Home") }) }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp)) {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(displayName.ifBlank { "(no display name)" }, style = MaterialTheme.typography.titleLarge)
                    if (email.isNotBlank()) Text(email, style = MaterialTheme.typography.bodyMedium)
                    Text("UID: ${user.uid}", style = MaterialTheme.typography.bodySmall)
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Your groups", style = MaterialTheme.typography.titleMedium)
                Row {
                    TextButton(onClick = { showJoinDialog = true }) { Text("Join") }
                    TextButton(onClick = { showCreateDialog = true }) { Text("New") }
                }
            }

            Spacer(Modifier.height(8.dp))
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                groups.isEmpty() -> Text("You’re not in any groups yet.")
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups, key = { it.first }) { (id, name) ->
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(name, style = MaterialTheme.typography.bodyLarge)
                                Text("Group ID: $id", style = MaterialTheme.typography.bodySmall)
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(id))
                                            Toast.makeText(context, "Copied group ID", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.ContentCopy, null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Copy ID")
                                    }
                                    OutlinedButton(
                                        onClick = { showInviteDialogForGroup = id to name },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.PersonAdd, null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Invite")
                                    }
                                    Button(
                                        onClick = { confirmLeaveId = id },
                                        enabled = leavingGroupId != id,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.ExitToApp, null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Leave")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onOpenPeers, modifier = Modifier.weight(1f)) { Text("Current Peers") }
                Button(onClick = onOpenLeaderboard, modifier = Modifier.weight(1f)) { Text("Leaderboard") }
            }

            Spacer(Modifier.height(16.dp))

            // 🔹 Incoming Invites Section
            if (invites.isNotEmpty()) {
                Text("Incoming Invites", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(invites) { invite ->
                        ElevatedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text("${invite["fromName"] ?: "Unknown"} invited you to ${invite["groupName"]}")
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        coroutineScope.launch {
                                            try {
                                                acceptInvite(invite)
                                                Toast.makeText(context, "Invite accepted!", Toast.LENGTH_SHORT).show()
                                            } catch (t: Throwable) {
                                                Toast.makeText(context, "Failed: ${t.localizedMessage}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }) { Text("Accept") }
                                    OutlinedButton(onClick = {
                                        coroutineScope.launch {
                                            try {
                                                declineInvite(invite)
                                                Toast.makeText(context, "Invite declined.", Toast.LENGTH_SHORT).show()
                                            } catch (t: Throwable) {
                                                Toast.makeText(context, "Failed: ${t.localizedMessage}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }) { Text("Decline") }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) { Text("Sign out") }
        }
    }

    // 🔹 Dialogs
    if (showCreateDialog) AlertDialog(
        onDismissRequest = { showCreateDialog = false },
        title = { Text("Create New Group") },
        text = {
            OutlinedTextField(
                value = newGroupName,
                onValueChange = { newGroupName = it },
                label = { Text("Group name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { TextButton(onClick = { createGroup() }) { Text("Create") } },
        dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") } }
    )

    if (showJoinDialog) AlertDialog(
        onDismissRequest = { showJoinDialog = false },
        title = { Text("Join Group") },
        text = {
            OutlinedTextField(
                value = joinCode,
                onValueChange = { joinCode = it },
                label = { Text("Enter group ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { TextButton(onClick = { joinGroup() }) { Text("Join") } },
        dismissButton = { TextButton(onClick = { showJoinDialog = false }) { Text("Cancel") } }
    )

    if (confirmLeaveId != null) AlertDialog(
        onDismissRequest = { confirmLeaveId = null },
        title = { Text("Leave Group?") },
        text = { Text("Are you sure you want to leave this group?") },
        confirmButton = {
            TextButton(onClick = {
                leaveGroup(confirmLeaveId!!)
                confirmLeaveId = null
            }) { Text("Leave") }
        },
        dismissButton = { TextButton(onClick = { confirmLeaveId = null }) { Text("Cancel") } }
    )

    if (showInviteDialogForGroup != null) {
        val (gid, gname) = showInviteDialogForGroup!!
        InviteDialog(
            groupId = gid,
            groupName = gname,
            onDismiss = { showInviteDialogForGroup = null }
        )
    }
}
