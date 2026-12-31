package com.ahuman.assistant.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ahuman.assistant.ui.screens.ChatImportScreen
import com.ahuman.assistant.ui.screens.ContactProfileScreen
import com.ahuman.assistant.ui.screens.ContactsScreen
import com.ahuman.assistant.ui.screens.DiagnosticsScreen
import com.ahuman.assistant.ui.screens.HomeScreen
import com.ahuman.assistant.ui.screens.KnowledgeScreen
import com.ahuman.assistant.ui.screens.LearningProgressScreen
import com.ahuman.assistant.ui.screens.ModelManagementScreen
import com.ahuman.assistant.ui.screens.ReviewScreen
import com.ahuman.assistant.ui.screens.SettingsScreen
import com.ahuman.assistant.ui.screens.SetupScreen
import com.ahuman.assistant.ui.screens.SuggestionDetailScreen
import com.ahuman.assistant.ui.screens.WelcomeScreen

object Routes {
    const val WELCOME = "welcome"
    const val SETUP = "setup"
    const val HOME = "home"
    const val CONTACTS = "contacts"
    const val CONTACT_PROFILE = "contact/{contactId}"
    const val LEARNING_PROGRESS = "learning"
    const val MODELS = "models"
    const val REVIEW = "review"
    const val SUGGESTION = "suggestion/{sessionId}"
    const val KNOWLEDGE = "knowledge"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"
    const val IMPORT = "import"

    fun contactProfile(contactId: String) = "contact/$contactId"
    fun suggestion(sessionId: String) = "suggestion/$sessionId"
}

private data class BottomDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

private val bottomDestinations = listOf(
    BottomDestination(Routes.HOME, "Home", Icons.Outlined.Home),
    BottomDestination(Routes.CONTACTS, "Contacts", Icons.Outlined.People),
    BottomDestination(Routes.REVIEW, "Review", Icons.Outlined.Insights),
    BottomDestination(Routes.SETTINGS, "Settings", Icons.Outlined.Settings),
)

@Composable
fun AHumanApp(
    viewModel: AHumanViewModel,
    startOnWelcome: Boolean,
    onWelcomeFinished: () -> Unit,
    editSessionId: String? = null,
    onEditSessionConsumed: () -> Unit = {},
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in bottomDestinations.map { it.route }

    // The notification's "Edit" action opens the in-app suggestion review screen.
    androidx.compose.runtime.LaunchedEffect(editSessionId) {
        val id = editSessionId ?: return@LaunchedEffect
        if (viewModel.exchanges.value.containsKey(id)) {
            navController.navigate(Routes.suggestion(id)) { launchSingleTop = true }
            onEditSessionConsumed()
        }
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomDestinations.forEach { dest ->
                        val selected = currentRoute == dest.route ||
                            (dest.route == Routes.CONTACTS && (currentRoute == Routes.CONTACT_PROFILE || currentRoute == Routes.LEARNING_PROGRESS))
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (currentRoute != dest.route) {
                                    navController.navigate(dest.route) {
                                        // HOME is the anchor of the bottom-tab back stack.
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = if (startOnWelcome) Routes.WELCOME else Routes.HOME,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.WELCOME) {
                WelcomeScreen(
                    onContinue = {
                        onWelcomeFinished()
                        navController.navigate(Routes.SETUP) {
                            popUpTo(Routes.WELCOME) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(Routes.SETUP) {
                SetupScreen(
                    viewModel = viewModel,
                    onDone = {
                        navController.navigate(Routes.HOME) {
                            popUpTo(Routes.SETUP) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(Routes.HOME) {
                HomeScreen(
                    viewModel = viewModel,
                    onOpenSetup = { navController.navigate(Routes.SETUP) { launchSingleTop = true } },
                    onOpenContacts = { navController.navigate(Routes.CONTACTS) { launchSingleTop = true } },
                    onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) { launchSingleTop = true } },
                    onOpenModels = { navController.navigate(Routes.MODELS) },
                    onOpenKnowledge = { navController.navigate(Routes.KNOWLEDGE) },
                    onOpenReview = { navController.navigate(Routes.REVIEW) { launchSingleTop = true } },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                    onOpenLearning = { navController.navigate(Routes.LEARNING_PROGRESS) },
                )
            }
            composable(Routes.CONTACTS) {
                ContactsScreen(
                    viewModel = viewModel,
                    onOpenProfile = { contactId -> navController.navigate(Routes.contactProfile(contactId)) },
                    onOpenImport = { contactId -> navController.navigate("${Routes.IMPORT}?contactId=$contactId") },
                )
            }
            composable(
                Routes.CONTACT_PROFILE,
                arguments = listOf(navArgument("contactId") { type = NavType.StringType }),
            ) { entry ->
                val contactId = entry.arguments?.getString("contactId").orEmpty()
                ContactProfileScreen(
                    viewModel = viewModel,
                    contactId = contactId,
                    onBack = { navController.popBackStack() },
                    onOpenImport = { navController.navigate("${Routes.IMPORT}?contactId=$contactId") },
                )
            }
            composable(Routes.LEARNING_PROGRESS) {
                LearningProgressScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                    onOpenContact = { id -> navController.navigate(Routes.contactProfile(id)) },
                )
            }
            composable(Routes.MODELS) {
                ModelManagementScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
            }
            composable(Routes.REVIEW) {
                ReviewScreen(
                    viewModel = viewModel,
                    onOpenSuggestion = { sessionId -> navController.navigate(Routes.suggestion(sessionId)) },
                    onOpenModels = { navController.navigate(Routes.MODELS) },
                    onOpenKnowledge = { navController.navigate(Routes.KNOWLEDGE) },
                )
            }
            composable(
                Routes.SUGGESTION,
                arguments = listOf(navArgument("sessionId") { type = NavType.StringType }),
            ) { entry ->
                val sessionId = entry.arguments?.getString("sessionId").orEmpty()
                SuggestionDetailScreen(
                    viewModel = viewModel,
                    sessionId = sessionId,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.KNOWLEDGE) {
                KnowledgeScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    viewModel = viewModel,
                    onOpenModels = { navController.navigate(Routes.MODELS) },
                    onOpenKnowledge = { navController.navigate(Routes.KNOWLEDGE) },
                    onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                    onOpenLearning = { navController.navigate(Routes.LEARNING_PROGRESS) },
                    onOpenSetup = { navController.navigate(Routes.SETUP) },
                )
            }
            composable(Routes.DIAGNOSTICS) {
                DiagnosticsScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
            }
            composable(
                "${Routes.IMPORT}?contactId={contactId}",
                arguments = listOf(navArgument("contactId") { type = NavType.StringType; defaultValue = "" }),
            ) { entry ->
                val contactId = entry.arguments?.getString("contactId").orEmpty()
                ChatImportScreen(
                    viewModel = viewModel,
                    initialContactId = contactId,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
