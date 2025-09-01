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

    fun startProximityFor(uid: String) {
        db.collection("groups")
            .whereArrayContains("members", uid)
            .get()
            .addOnSuccessListener { snap ->
                val groupIds = snap.documents.map { it.id }
                if (groupIds.isNotEmpty()) onStartProximity(uid, groupIds)
                // Navigate regardless; screens now show pickers & handle empty gracefully
                navController.navigate(NavRoutes.Home) {
                    popUpTo(NavRoutes.Login) { inclusive = true }
                }
            }
            .addOnFailureListener {
                // Navigate anyway; user can still use UI. You can show a toast if desired.
                navController.navigate(NavRoutes.Home) {
                    popUpTo(NavRoutes.Login) { inclusive = true }
                }
            }
    }

    LaunchedEffect(Unit) {
        auth.currentUser?.uid?.let { uid ->
            // ✅ Use membership from Firestore, not a fabricated per-user group
            startProximityFor(uid)
        }
    }

    NavHost(navController, startDestination = NavRoutes.Login) {
        composable(NavRoutes.Login) {
            LoginScreen(
                onLoginSuccess = { uid, _ignored ->
                    // Re-fetch to ensure we use authoritative membership
                    startProximityFor(uid)
                },
                onNavigateToSignup = { navController.navigate(NavRoutes.Signup) }
            )
        }
        composable(NavRoutes.Signup) {
            SignupScreen(
                onSignedUp = { uid, groups ->
                    // Signup already returns the groups chosen/created → use those
                    onStartProximity(uid, groups)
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
