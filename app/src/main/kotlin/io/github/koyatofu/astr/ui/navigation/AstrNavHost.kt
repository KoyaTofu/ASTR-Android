package io.github.koyatofu.astr.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.koyatofu.astr.ui.home.HomeRoute
import io.github.koyatofu.astr.ui.home.HomeScreen
import kotlinx.serialization.Serializable

@Serializable
object Home

@Composable
fun AstrNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = Home,
        modifier = modifier
    ) {
        composable<Home> {
            HomeRoute()
        }
    }
}
