package com.socially.proxymity.nav

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.socially.proxymity.ui.leaderboard.LeaderboardScreen
import com.socially.proxymity.ui.login.LoginScreen
import com.socially.proxymity.ui.signup.SignupScreen

@Composable
fun AppNav(navController: NavHostController = rememberNavController()) {
    NavHost(navController = navController, startDestination = NavRoute.Login.route) {
        composable(NavRoute.Login.route) {
            LoginScreen(
                onLoginSuccess = { _username ->
                    // You can store username in a shared VM if needed
                    navController.navigate(NavRoute.Leaderboard.route) {
                        popUpTo(NavRoute.Login.route) { inclusive = true }
                    }
                },
                onNavigateToSignup = {
                    navController.navigate(NavRoute.SignUp.route)
                }
            )
        }
        composable(NavRoute.SignUp.route) {
            SignupScreen(
                onDone = {
                    navController.navigate(NavRoute.Leaderboard.route) {
                        popUpTo(NavRoute.Login.route) { inclusive = true }
                    }
                },
                onBackToLogin = { navController.popBackStack() }
            )
        }
        composable(NavRoute.Leaderboard.route) {
            LeaderboardScreen()
        }
    }
}
