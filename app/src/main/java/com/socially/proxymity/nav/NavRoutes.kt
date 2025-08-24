package com.socially.proxymity.nav

sealed class NavRoute(val route: String) {
    data object Login : NavRoute("login")
    data object SignUp : NavRoute("signup")
    data object Leaderboard : NavRoute("leaderboard")
}