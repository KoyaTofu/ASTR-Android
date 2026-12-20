package io.github.koyatofu.astr.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.koyatofu.astr.ui.home.HomeRoute
import io.github.koyatofu.astr.ui.settings.SettingsRoute
import kotlinx.serialization.Serializable

@Serializable
object Home

@Serializable
object Settings

@Composable
fun AstrNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = Home,
        modifier = modifier
    ) {
        composable<Home> {
            HomeRoute(onOpenSettings = { navController.navigate(Settings) })
        }
        composable<Settings> {
            SettingsRoute(onBack = { navController.navigateUp() })
        }
    }
}
