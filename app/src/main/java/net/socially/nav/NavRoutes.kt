package net.socially.nav

sealed class NavRoute(val route: String) {
    data object Login : NavRoute("login")
    data object SignUp : NavRoute("signup")
    data object Leaderboard : NavRoute("leaderboard")
    data object Home : NavRoute("home")
    data object Peers : NavRoute("peers")
}