package com.pocketpaper32.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.pocketpaper32.ui.screens.DashboardScreen
import com.pocketpaper32.ui.screens.FileManagerScreen
import com.pocketpaper32.ui.screens.PluginsScreen
import com.pocketpaper32.ui.screens.RuntimeSetupScreen
import com.pocketpaper32.ui.screens.TerminalScreen
import com.pocketpaper32.ui.screens.TextEditorScreen
import com.pocketpaper32.ui.viewmodel.MainViewModel

sealed class BottomRoute(val route: String, val label: String, val icon: ImageVector) {
    data object Dashboard : BottomRoute("dashboard", "Dashboard", Icons.Filled.Dashboard)
    data object Terminal : BottomRoute("terminal", "Terminal", Icons.Filled.Terminal)
    data object Files : BottomRoute("files", "Files", Icons.Filled.Folder)
    data object Plugins : BottomRoute("plugins", "Plugins", Icons.Filled.Extension)
}

object SubRoute {
    const val RUNTIME_SETUP = "runtime_setup"
    const val TEXT_EDITOR = "text_editor"
}

@Composable
fun PocketPaperNav(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.uiMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val bottomTabs = listOf(
        BottomRoute.Dashboard,
        BottomRoute.Terminal,
        BottomRoute.Files,
        BottomRoute.Plugins
    )

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute in bottomTabs.map { it.route }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = BottomRoute.Dashboard.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(BottomRoute.Dashboard.route) {
                DashboardScreen(
                    viewModel = viewModel,
                    onOpenRuntimeSetup = {
                        navController.navigate(SubRoute.RUNTIME_SETUP)
                    }
                )
            }
            composable(BottomRoute.Terminal.route) {
                TerminalScreen(viewModel = viewModel)
            }
            composable(BottomRoute.Files.route) {
                FileManagerScreen(
                    viewModel = viewModel,
                    onOpenEditor = {
                        navController.navigate(SubRoute.TEXT_EDITOR)
                    }
                )
            }
            composable(BottomRoute.Plugins.route) {
                PluginsScreen(viewModel = viewModel)
            }
            composable(SubRoute.RUNTIME_SETUP) {
                RuntimeSetupScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(SubRoute.TEXT_EDITOR) {
                TextEditorScreen(
                    viewModel = viewModel,
                    onClose = { navController.popBackStack() }
                )
            }
        }
    }
}
