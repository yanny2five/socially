package net.socially.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import net.socially.ui.HomeScreen
import net.socially.ui.PeersScreen
import net.socially.ui.leaderboard.LeaderboardScreen
import net.socially.ui.login.LoginScreen
import net.socially.ui.signup.SignupScreen

@Composable
fun AppNav(
    onStartProximity: (uid: String, groups: List<String>) -> Unit,
    onStopProximity: () -> Unit,
    onSignOut: () -> Unit,
    navController: NavHostController = rememberNavController()
) {
    val auth = FirebaseAuth.getInstance()
    val db = FirebaseFirestore.getInstance()

    // ✅ Original startup function
    fun startProximityFor(uid: String) {
        db.collection("groups")
            .whereArrayContains("members", uid)
            .get()
            .addOnSuccessListener { snap ->
                val groupIds = snap.documents.map { it.id }
                if (groupIds.isNotEmpty()) onStartProximity(uid, groupIds)
                // Navigate regardless
                navController.navigate(NavRoutes.Home) {
                    popUpTo(NavRoutes.Login) { inclusive = true }
                }
            }
            .addOnFailureListener {
                navController.navigate(NavRoutes.Home) {
                    popUpTo(NavRoutes.Login) { inclusive = true }
                }
            }
    }

    // ✅ 🔄 Real-time watcher for live group membership
    fun watchGroupsFor(uid: String) {
        db.collection("groups")
            .whereArrayContains("members", uid)
            .addSnapshotListener { snap, _ ->
                val currentGroups = snap?.documents?.map { it.id } ?: emptyList()
                onStartProximity(uid, currentGroups)
            }
    }

    // ✅ When app launches
    LaunchedEffect(Unit) {
        auth.currentUser?.uid?.let { uid ->
            startProximityFor(uid)
            watchGroupsFor(uid) // 👈 Live sync group membership
        }
    }

    NavHost(navController, startDestination = NavRoutes.Login) {
        composable(NavRoutes.Login) {
            LoginScreen(
                onLoginSuccess = { uid, _ignored ->
                    startProximityFor(uid)
                    watchGroupsFor(uid) // 👈 also live sync on login
                },
                onNavigateToSignup = { navController.navigate(NavRoutes.Signup) }
            )
        }

        composable(NavRoutes.Signup) {
            SignupScreen(
                onSignedUp = { uid, groups ->
                    onStartProximity(uid, groups)
                    watchGroupsFor(uid) // 👈 sync immediately
                    navController.navigate(NavRoutes.Home) {
                        popUpTo(NavRoutes.Login) { inclusive = true }
                    }
                },
                onCancel = { navController.popBackStack() }
            )
        }

        composable(NavRoutes.Home) {
            HomeScreen(
                onOpenLeaderboard = { navController.navigate(NavRoutes.Leaderboard) },
                onOpenPeers = { navController.navigate(NavRoutes.Peers) },
                onSignOut = {
                    onSignOut(); onStopProximity()
                    navController.navigate(NavRoutes.Login) { popUpTo(0) { inclusive = true } }
                }
            )
        }

        composable(NavRoutes.Peers) { PeersScreen() }
        composable(NavRoutes.Leaderboard) { LeaderboardScreen() }
    }
}
