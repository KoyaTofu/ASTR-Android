package io.github.koyatofu.astr.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.koyatofu.astr.ui.conversation.ConversationRoute
import io.github.koyatofu.astr.ui.memory.MemoryRoute
import io.github.koyatofu.astr.ui.onboarding.OnboardingRoute
import io.github.koyatofu.astr.ui.settings.SettingsRoute
import io.github.koyatofu.astr.ui.timetable.TimetableRoute
import io.github.koyatofu.astr.ui.twin.TwinRoute
import kotlinx.serialization.Serializable

@Serializable
object Conversation

@Serializable
object Settings

@Serializable
object TimetableSettings

@Serializable
object MemoryShelves

@Serializable
object Onboarding

@Serializable
object TwinSettings

@Composable
fun AstrNavHost(modifier: Modifier = Modifier, viewModel: StartViewModel = hiltViewModel()) {
    val needsSetup by viewModel.needsSetup.collectAsStateWithLifecycle()
    val start: Any = when (needsSetup) {
        null -> return
        true -> Onboarding
        false -> Conversation
    }
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = start,
        modifier = modifier
    ) {
        composable<Onboarding> {
            OnboardingRoute(
                onOpenTimetable = { navController.navigate(TimetableSettings) },
                onFinished = {
                    navController.navigate(Conversation) {
                        popUpTo(Onboarding) { inclusive = true }
                    }
                }
            )
        }
        composable<Conversation> {
            ConversationRoute(
                onOpenSettings = { navController.navigate(Settings) },
                onOpenTimetable = { navController.navigate(TimetableSettings) }
            )
        }
        composable<Settings> {
            SettingsRoute(
                onBack = { navController.navigateUp() },
                onOpenTimetable = { navController.navigate(TimetableSettings) },
                onOpenMemory = { navController.navigate(MemoryShelves) },
                onOpenTwin = { navController.navigate(TwinSettings) }
            )
        }
        composable<TimetableSettings> {
            TimetableRoute(onBack = { navController.navigateUp() })
        }
        composable<TwinSettings> {
            TwinRoute(onBack = { navController.navigateUp() })
        }
        composable<MemoryShelves> {
            MemoryRoute(onBack = { navController.navigateUp() })
        }
    }
}
