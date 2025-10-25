package net.socially.ui

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import net.socially.service.InviteManager

data class GroupUi(
    val id: String,
    val name: String,
    val photoUrl: String? = null
)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenLeaderboard: () -> Unit,
    onOpenPeers: () -> Unit,
    onSignOut: () -> Unit
) {
    val auth = FirebaseAuth.getInstance()
    val db = FirebaseFirestore.getInstance()
    val storage = FirebaseStorage.getInstance()
    val user = auth.currentUser ?: return
    val context = LocalContext.current

    var displayName by remember { mutableStateOf(user.displayName ?: "User") }
    var profilePicUrl by remember { mutableStateOf<String?>(null) }
    var groups by remember { mutableStateOf<List<GroupUi>>(emptyList()) }

    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var showInviteDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmLeaveId by remember { mutableStateOf<String?>(null) }
    var showInboxDialog by remember { mutableStateOf(false) }
    var showMembersDialog by remember { mutableStateOf<String?>(null) }

    var inviteCount by remember { mutableStateOf(0) }
    var previousInviteIds by remember { mutableStateOf(setOf<String>()) }

    // Load user profile
    LaunchedEffect(user.uid) {
        db.collection("users").document(user.uid).get()
            .addOnSuccessListener { doc ->
                displayName = doc.getString("displayName") ?: "User"
                profilePicUrl = doc.getString("photoUrl")
            }
    }

    // Live groups
    DisposableEffect(user.uid) {
        val listener = db.collection("groups")
            .whereArrayContains("members", user.uid)
            .addSnapshotListener { snap, e ->
                if (e != null) {
                    Log.e("HomeScreen", "Groups listener error", e)
                    return@addSnapshotListener
                }
                groups = snap?.documents?.map { d ->
                    GroupUi(
                        id = d.id,
                        name = d.getString("name") ?: "Unnamed",
                        photoUrl = d.getString("groupPhotoUrl")
                    )
                } ?: emptyList()
            }
        onDispose { listener.remove() }
    }

    // Live invites
    DisposableEffect(user.uid) {
        val listener = db.collection("invites")
            .whereEqualTo("toUid", user.uid)
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snap, _ ->
                val docs = snap?.documents ?: emptyList()
                inviteCount = docs.size
                val ids = docs.map { it.id }.toSet()
                val newIds = ids - previousInviteIds
                if (newIds.isNotEmpty()) {
                    docs.filter { it.id in newIds }.forEach {
                        val from = it.getString("fromName") ?: "Someone"
                        val group = it.getString("groupName") ?: "a group"
                        Toast.makeText(context, "📩 $from invited you to $group!", Toast.LENGTH_LONG).show()
                    }
                }
                previousInviteIds = ids
            }
        onDispose { listener.remove() }
    }

    // Profile photo picker
    val pfpPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri ?: return@rememberLauncherForActivityResult
            val ref = storage.reference.child("user_pfps/${user.uid}/profile.jpg")
            ref.putFile(uri)
                .continueWithTask { ref.downloadUrl }
                .addOnSuccessListener { url ->
                    val link = url.toString()
                    profilePicUrl = link
                    db.collection("users").document(user.uid).update("photoUrl", link)
                }
        }

    val gradient = Brush.verticalGradient(listOf(Color(0xFFF0F4FF), Color(0xFFC3DAFE)))

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Socially", color = Color(0xFF1E3A8A), fontWeight = FontWeight.Bold) },
                actions = {
                    Box {
                        IconButton(onClick = { showInboxDialog = true }) {
                            Icon(Icons.Default.Mail, contentDescription = "Invites", tint = Color(0xFF1E3A8A))
                        }
                        if (inviteCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = (-4).dp, y = 4.dp)
                                    .size(18.dp)
                                    .background(Color.Red, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(inviteCount.toString(), color = Color.White, fontSize = 10.sp)
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        },
        containerColor = Color.Transparent
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .background(gradient)
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ProfileCard(profilePicUrl, displayName, user.email ?: "", onPick = { pfpPicker.launch("image/*") })
            Spacer(Modifier.height(24.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Your Groups", color = Color(0xFF1E3A8A), fontWeight = FontWeight.SemiBold)
                Row {
                    TextButton(onClick = { showJoinDialog = true }) { Text("Join") }
                    TextButton(onClick = { showCreateDialog = true }) { Text("New") }
                }
            }

            Spacer(Modifier.height(8.dp))
            if (groups.isEmpty()) {
                Text("You’re not in any groups yet 💫", color = Color.Gray)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(groups) { g ->
                        GroupBubble(
                            group = g,
                            onInvite = { showInviteDialog = g.id to g.name },
                            onMembers = { showMembersDialog = g.id },
                            onLeave = { confirmLeaveId = g.id },
                            onUploadPhoto = { uri ->
                                val ref = storage.reference.child("group_pics/${g.id}/photo.jpg")
                                ref.putFile(uri)
                                    .continueWithTask { ref.downloadUrl }
                                    .addOnSuccessListener { url ->
                                        db.collection("groups").document(g.id)
                                            .update("groupPhotoUrl", url.toString())
                                    }
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(30.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                Button(
                    onClick = onOpenLeaderboard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .shadow(elevation = 2.dp, shape = MaterialTheme.shapes.medium),
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    contentPadding = PaddingValues()
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color(0xFF3B82F6),
                                        Color(0xFF6366F1)
                                    )
                                ),
                                shape = MaterialTheme.shapes.medium
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "View Leaderboard",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onSignOut) {
                Icon(Icons.Default.ExitToApp, null)
                Spacer(Modifier.width(8.dp))
                Text("Sign Out")
            }
        }
    }


    if (showCreateDialog)
        CreateGroupDialog(db, user.uid, { showCreateDialog = false }) { /* no manual add */ }

    if (showJoinDialog)
        JoinGroupDialog(db, user.uid, { showJoinDialog = false }) { /* no manual add */ }

    if (showInviteDialog != null) {
        val (gid, name) = showInviteDialog!!
        InviteDialog(gid, name) { showInviteDialog = null }
    }
    if (confirmLeaveId != null)
        LeaveGroupDialog(db, confirmLeaveId!!) { confirmLeaveId = null }
    if (showInboxDialog)
        InviteInboxDialog(db, user.uid) { showInboxDialog = false }
    if (showMembersDialog != null)
        MembersDialog(db, showMembersDialog!!) { showMembersDialog = null }
}


@Composable
fun ProfileCard(photo: String?, name: String, email: String, onPick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(Color.White.copy(alpha = 0.9f))) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
            Box(contentAlignment = Alignment.BottomEnd) {
                Box(
                    Modifier.size(100.dp).clip(CircleShape).background(Color(0xFFE0E7FF)).clickable { onPick() },
                    contentAlignment = Alignment.Center
                ) {
                    if (photo != null)
                        Image(rememberAsyncImagePainter(photo), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Text("Add", color = Color(0xFF1E3A8A))
                }
                Icon(
                    Icons.Default.Edit, null, tint = Color(0xFF1E3A8A),
                    modifier = Modifier
                        .size(26.dp)
                        .background(Color.White, CircleShape)
                        .padding(4.dp)
                        .align(Alignment.BottomEnd)
                        .clickable { onPick() }
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(name, fontWeight = FontWeight.Bold)
            Text(email, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/* --- GroupBubble --- */
@Composable
fun GroupBubble(
    group: GroupUi,
    onInvite: () -> Unit,
    onMembers: () -> Unit,
    onLeave: () -> Unit,
    onUploadPhoto: (Uri) -> Unit
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let(onUploadPhoto)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Box(
                Modifier
                    .size(110.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFDBEAFE))
                    .clickable { picker.launch("image/*") },
                contentAlignment = Alignment.Center
            ) {
                if (!group.photoUrl.isNullOrEmpty())
                    Image(
                        rememberAsyncImagePainter(group.photoUrl),
                        null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                else Text(group.name.take(2).uppercase(), color = Color(0xFF1E3A8A), fontWeight = FontWeight.Bold)
            }
            Icon(
                Icons.Default.Edit, null, tint = Color(0xFF1E3A8A),
                modifier = Modifier
                    .size(22.dp)
                    .background(Color.White, CircleShape)
                    .padding(3.dp)
                    .align(Alignment.BottomEnd)
                    .clickable { picker.launch("image/*") }
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(group.name)
        Row {
            TextButton(onClick = onInvite) { Text("Invite") }
            TextButton(onClick = onMembers) { Text("Members") }
        }
        TextButton(onClick = onLeave) { Text("Leave", color = Color.Gray) }
    }
}

/* --- CreateGroupDialog --- */
@Composable
fun CreateGroupDialog(
    db: FirebaseFirestore,
    uid: String,
    onDismiss: () -> Unit,
    onCreated: (GroupUi) -> Unit
) {
    var name by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Group") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Group Name") })
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isBlank()) return@TextButton
                val ref = db.collection("groups").document()
                ref.set(mapOf("name" to name, "members" to listOf(uid), "points" to mapOf(uid to 0L)))
                    .addOnSuccessListener {
                        Toast.makeText(ctx, "Group created!", Toast.LENGTH_SHORT).show()
                        onCreated(GroupUi(ref.id, name))
                        onDismiss()
                    }
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/* --- JoinGroupDialog --- */
@Composable
fun JoinGroupDialog(
    db: FirebaseFirestore,
    uid: String,
    onDismiss: () -> Unit,
    onJoined: (GroupUi) -> Unit
) {
    var code by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join Group") },
        text = { OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Group ID") }) },
        confirmButton = {
            TextButton(onClick = {
                if (code.isBlank()) return@TextButton
                val ref = db.collection("groups").document(code)
                ref.get().addOnSuccessListener { doc ->
                    if (!doc.exists()) {
                        Toast.makeText(ctx, "Not found", Toast.LENGTH_SHORT).show()
                        return@addOnSuccessListener
                    }
                    ref.update("members", FieldValue.arrayUnion(uid))
                    ref.update("points.$uid", 0)
                    val gName = doc.getString("name") ?: "Unnamed"
                    val gPhoto = doc.getString("groupPhotoUrl")
                    onJoined(GroupUi(code, gName, gPhoto))
                    Toast.makeText(ctx, "Joined!", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            }) { Text("Join") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}


@Composable
fun LeaveGroupDialog(
    db: FirebaseFirestore,
    gid: String,
    onDismiss: () -> Unit
) {
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Leave Group") },
        text = { Text("Are you sure you want to leave this group?") },
        confirmButton = {
            TextButton(onClick = {
                val ref = db.collection("groups").document(gid)
                ref.update("members", FieldValue.arrayRemove(uid), "points.$uid", FieldValue.delete())
                    .addOnSuccessListener {
                        ref.get().addOnSuccessListener { doc ->
                            val members = doc.get("members") as? List<*> ?: emptyList<Any>()
                            if (members.isEmpty()) ref.delete()
                        }
                        Toast.makeText(ctx, "Left group", Toast.LENGTH_SHORT).show()
                    }
                onDismiss()
            }) { Text("Leave") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/* --- InviteDialog --- */
@Composable
fun InviteDialog(groupId: String, groupName: String, onDismiss: () -> Unit) {
    val db = FirebaseFirestore.getInstance()
    val user = FirebaseAuth.getInstance().currentUser ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Invite to $groupName") },
        text = {
            OutlinedTextField(
                value = target,
                onValueChange = { target = it },
                label = { Text("Friend’s display name") }
            )
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    try {
                        val snap = db.collection("users")
                            .whereEqualTo("displayName", target.trim())
                            .get()
                            .await()
                        if (snap.isEmpty) {
                            Toast.makeText(ctx, "User not found", Toast.LENGTH_SHORT).show()
                        } else {
                            val toUid = snap.documents.first().id
                            InviteManager.sendInvite(
                                fromUid = user.uid,
                                fromName = user.displayName ?: "Unknown",
                                toUid = toUid,
                                groupId = groupId,
                                groupName = groupName
                            )
                            Toast.makeText(ctx, "Invite sent", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }) { Text("Send") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/* --- InviteInboxDialog --- */
@Composable
fun InviteInboxDialog(db: FirebaseFirestore, uid: String, onDismiss: () -> Unit) {
    var invites by remember { mutableStateOf<List<Pair<String, Map<String, Any>>>>(emptyList()) }
    val ctx = LocalContext.current

    DisposableEffect(uid) {
        val listener = db.collection("invites")
            .whereEqualTo("toUid", uid)
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snap, _ ->
                invites = (snap?.documents ?: emptyList()).map { it.id to (it.data ?: emptyMap()) }
            }
        onDispose { listener.remove() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your Invites", color = Color(0xFF1E3A8A), fontWeight = FontWeight.Bold) },
        text = {
            if (invites.isEmpty()) {
                Text("No invites right now 🎉", color = Color.Gray)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    invites.forEach { (inviteId, inv) ->
                        val from = inv["fromName"]?.toString() ?: "Unknown"
                        val groupName = inv["groupName"]?.toString() ?: "Unknown"
                        val groupId = inv["groupId"]?.toString() ?: ""
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text("$from invited you to join:")
                                Text(groupName, color = Color(0xFF1E3A8A), fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        db.collection("groups").document(groupId)
                                            .update("members", FieldValue.arrayUnion(uid))
                                            .addOnSuccessListener {
                                                db.collection("groups").document(groupId)
                                                    .update("points.$uid", FieldValue.increment(0))
                                                db.collection("invites").document(inviteId).delete()
                                                Toast.makeText(ctx, "Joined $groupName!", Toast.LENGTH_SHORT).show()
                                            }
                                            .addOnFailureListener {
                                                Toast.makeText(ctx, "Join failed", Toast.LENGTH_SHORT).show()
                                            }
                                    }) { Text("Accept") }

                                    OutlinedButton(onClick = {
                                        db.collection("invites").document(inviteId).delete()
                                            .addOnSuccessListener {
                                                Toast.makeText(ctx, "Invite declined", Toast.LENGTH_SHORT).show()
                                            }
                                            .addOnFailureListener {
                                                Toast.makeText(ctx, "Decline failed", Toast.LENGTH_SHORT).show()
                                            }
                                    }) { Text("Decline") }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/* --- MembersDialog --- */
@Composable
fun MembersDialog(
    db: FirebaseFirestore,
    groupId: String,
    onDismiss: () -> Unit
) {
    var members by remember { mutableStateOf<List<Map<String, String>>>(emptyList()) }

    LaunchedEffect(groupId) {
        try {
            val doc = db.collection("groups").document(groupId).get().await()
            val memberUids = doc.get("members") as? List<*> ?: emptyList<Any>()
            val fetched = mutableListOf<Map<String, String>>()
            for (uid in memberUids.filterIsInstance<String>()) {
                val userDoc = db.collection("users").document(uid).get().await()
                fetched.add(
                    mapOf(
                        "name" to (userDoc.getString("displayName") ?: "Unknown"),
                        "email" to (userDoc.getString("email") ?: ""),
                        "photo" to (userDoc.getString("photoUrl") ?: "")
                    )
                )
            }
            members = fetched
        } catch (e: Exception) {
            Log.e("MembersDialog", "Error loading members", e)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Group Members", color = Color(0xFF1E3A8A), fontWeight = FontWeight.Bold) },
        text = {
            if (members.isEmpty()) {
                Text("No members found.", color = Color.Gray)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    members.forEach { m ->
                        Card(
                            Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFFF8FAFF))
                        ) {
                            Row(
                                Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(45.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFE0E7FF)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val photo = m["photo"].orEmpty()
                                    if (photo.isNotEmpty()) {
                                        Image(
                                            painter = rememberAsyncImagePainter(photo),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Text(
                                            (m["name"] ?: "?").take(1).uppercase(),
                                            color = Color(0xFF1E3A8A),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(m["name"] ?: "Unknown", fontWeight = FontWeight.SemiBold)
                                    Text(m["email"] ?: "", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
