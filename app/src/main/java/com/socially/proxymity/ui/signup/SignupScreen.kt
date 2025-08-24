package com.socially.proxymity.ui.signup

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.socially.proxymity.auth.GroupOption
import com.socially.proxymity.auth.SignupViewModel

@Composable
fun SignupScreen(
    onDone: () -> Unit,
    onBackToLogin: () -> Unit = {}
) {
    val vm: SignupViewModel = viewModel()
    val ui by vm.ui.collectAsState()
    val TAG = "SignupScreen"

    // When an error appears, log it loudly once
    LaunchedEffect(ui.error) {
        ui.error?.let { Log.e(TAG, "Failed to load groups: $it") }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Create account", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = ui.email,
            onValueChange = vm::updateEmail,
            label = { Text("Email") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = ui.password,
            onValueChange = vm::updatePassword,
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        // Show any generic auth error too
        if (ui.error != null) {
            Spacer(Modifier.height(8.dp))
            Text(ui.error ?: "", color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(16.dp))
        Text("Pick groups", style = MaterialTheme.typography.titleMedium)

        when {
            ui.groupsLoading -> {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            ui.groups.isNotEmpty() -> {
                Spacer(Modifier.height(4.dp))
                GroupList(
                    groups = ui.groups,
                    selected = ui.selectedGroupIds,
                    onToggle = vm::toggleGroup,
                    modifier = Modifier.weight(1f, fill = true)
                )
            }
            else -> {
                // Empty state — either truly no groups or a load failure
                Spacer(Modifier.height(8.dp))
                val msg = ui.error ?: "No groups found. Add some groups in Firestore."
                Text(msg, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        // requires: fun reloadGroups() in your SignupViewModel (calls loadGroups())
                        vm.reloadGroups()
                    }
                ) { Text("Retry loading groups") }
                Spacer(Modifier.weight(1f))
            }
        }

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { vm.signUpAndJoinGroups(onSuccess = onDone) },
            enabled = !ui.isLoading,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (ui.isLoading) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text("Create account & continue")
        }
        TextButton(onClick = onBackToLogin, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Back to login")
        }
    }
}

@Composable
private fun GroupList(
    groups: List<GroupOption>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier) {
        items(groups) { g ->
            val checked = g.id in selected
            ListItem(
                headlineContent = { Text(g.name) },
                supportingContent = { Text(g.id) },
                trailingContent = { Checkbox(checked = checked, onCheckedChange = { onToggle(g.id) }) }
            )
            HorizontalDivider()
        }
    }
}
