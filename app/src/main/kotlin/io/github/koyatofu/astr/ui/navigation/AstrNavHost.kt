package io.github.koyatofu.astr.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.koyatofu.astr.ui.conversation.ConversationRoute
import io.github.koyatofu.astr.ui.settings.SettingsRoute
import kotlinx.serialization.Serializable

@Serializable
object Conversation

@Serializable
object Settings

@Composable
fun AstrNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = Conversation,
        modifier = modifier
    ) {
        composable<Conversation> {
            ConversationRoute(onOpenSettings = { navController.navigate(Settings) })
        }
        composable<Settings> {
            SettingsRoute(onBack = { navController.navigateUp() })
        }
    }
}
