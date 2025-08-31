package net.socially.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch
import net.socially.data.UserPrefs
import net.socially.ui.HomeScreen
import net.socially.ui.PeersScreen
import net.socially.ui.leaderboard.LeaderboardScreen
import net.socially.ui.login.LoginScreen
import net.socially.ui.signup.SignupScreen

@Composable
fun AppNav(navController: NavHostController = rememberNavController()) {
    val auth = remember { FirebaseAuth.getInstance() }
    val start = if (auth.currentUser != null) NavRoute.Home.route else NavRoute.Login.route
    val scope = rememberCoroutineScope()
    val appCtx = LocalContext.current

    NavHost(navController = navController, startDestination = start) {
        composable(NavRoute.Login.route) {
            LoginScreen(
                onLoginSuccess = {
                    val user = auth.currentUser
                    if (user != null) {
                        scope.launch {
                            UserPrefs.saveLogin(
                                context = appCtx,
                                uid = user.uid,
                                email = user.email,
                                displayName = user.displayName
                            )
                        }
                    }
                    navController.navigate(NavRoute.Home.route) {
                        popUpTo(NavRoute.Login.route) { inclusive = true }
                    }
                },
                onNavigateToSignup = { navController.navigate(NavRoute.SignUp.route) }
            )
        }
        composable(NavRoute.SignUp.route) {
            SignupScreen(
                onDone = {
                    val user = auth.currentUser
                    if (user != null) {
                        scope.launch {
                            UserPrefs.saveLogin(
                                context = appCtx,
                                uid = user.uid,
                                email = user.email,
                                displayName = user.displayName
                            )
                        }
                    }
                    navController.navigate(NavRoute.Home.route) {
                        popUpTo(NavRoute.Login.route) { inclusive = true }
                    }
                },
                onBackToLogin = { navController.popBackStack() }
            )
        }
        composable(NavRoute.Home.route) {
            HomeScreen(
                onOpenLeaderboard = { navController.navigate(NavRoute.Leaderboard.route) },
                onOpenPeers = { navController.navigate(NavRoute.Peers.route) },
                onSignOut = {
                    auth.signOut()
                    scope.launch { UserPrefs.clear(appCtx) }
                    navController.navigate(NavRoute.Login.route) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }
        composable(NavRoute.Peers.route) {
            PeersScreen(onBack = { navController.popBackStack() })
        }
        composable(NavRoute.Leaderboard.route) {
            LeaderboardScreen(onBack = { navController.popBackStack() })
        }
    }
}
