package com.aidaily.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.aidaily.app.ui.screens.DraftScreen
import com.aidaily.app.ui.screens.InboxScreen
import com.aidaily.app.ui.screens.ManualTaskScreen
import com.aidaily.app.ui.screens.PlanScreen
import com.aidaily.app.ui.screens.RhythmScreen
import com.aidaily.app.ui.screens.SettingsScreen
import com.aidaily.app.ui.screens.TaskDetailScreen
import com.aidaily.app.ui.screens.TodayScreen
import com.aidaily.app.ui.sheets.DemoConsoleSheet
import com.aidaily.app.ui.sheets.ReplanPreviewSheet
import com.aidaily.app.ui.components.BrandMark
import com.aidaily.core.ui.theme.DailyPalette
import com.aidaily.core.ui.theme.DailyTheme
import kotlinx.coroutines.flow.collectLatest

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("today", "今天", Icons.Rounded.WbSunny),
    Tab("plan", "计划", Icons.Rounded.CalendarMonth),
    Tab("rhythm", "节奏", Icons.Rounded.Spa),
    Tab("inbox", "收件箱", Icons.Rounded.Inventory2),
)

@Composable
fun DailyApp(viewModel: AppViewModel) {
    DailyTheme {
        val state by viewModel.state.collectAsState()
        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route ?: "today"
        val showBottomBar = currentRoute in tabs.map { it.route }
        val snackbarHostState = remember { SnackbarHostState() }
        var showDemoConsole by rememberSaveable { mutableStateOf(false) }

        fun navigateToTab(route: String) {
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshSystemCapabilities()
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        LaunchedEffect(Unit) {
            viewModel.navigation.collectLatest { event ->
                when (event) {
                    AppNavigation.ToToday -> navController.navigate("today") {
                        popUpTo("today") { inclusive = false }
                        launchSingleTop = true
                    }
                    AppNavigation.Back -> {
                        if (!navController.popBackStack()) {
                            navController.navigate("today") { launchSingleTop = true }
                        }
                    }
                    is AppNavigation.OpenDraft -> navController.navigate("draft/${event.draftId}")
                    is AppNavigation.OpenTask -> navController.navigate("task/${event.taskId}")
                    AppNavigation.OpenManual -> navController.navigate("manual?prefill=")
                }
            }
        }

        LaunchedEffect(state.message?.id) {
            val message = state.message ?: return@LaunchedEffect
            val result = snackbarHostState.showSnackbar(
                message = message.text,
                actionLabel = message.actionLabel,
                withDismissAction = message.actionLabel != null,
                duration = if (message.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.actOnMessage(message.id) else viewModel.dismissMessage(message.id)
        }

        if (!state.loaded) {
            Box(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BrandMark(size = 42)
                    CircularProgressIndicator(modifier = Modifier.padding(top = 18.dp).then(Modifier), strokeWidth = 2.5.dp)
                    Text("正在把今天收好…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                }
            }
            return@DailyTheme
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        shape = RoundedCornerShape(16.dp),
                        containerColor = if (isSystemInDarkTheme()) DailyPalette.NightRaised else DailyPalette.PineDeep,
                        contentColor = DailyPalette.Card,
                        actionColor = DailyPalette.OchrePale,
                        actionContentColor = DailyPalette.OchrePale,
                        dismissActionContentColor = DailyPalette.Card.copy(alpha = 0.7f),
                    )
                }
            },
            bottomBar = {
                if (showBottomBar) {
                    AppBottomBar(currentRoute = currentRoute, onSelectTab = ::navigateToTab)
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = "today",
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            ) {
                composable("today") {
                    TodayScreen(
                        state = state,
                        viewModel = viewModel,
                        onOpenSettings = { navController.navigate("settings") },
                        onOpenDemoConsole = { showDemoConsole = true },
                        onOpenDraft = { id -> navController.navigate("draft/$id") },
                        onOpenInbox = { navigateToTab("inbox") },
                        onOpenTask = { id -> navController.navigate("task/$id") },
                        onOpenPlan = { navigateToTab("plan") },
                        onOpenRhythm = { navigateToTab("rhythm") },
                        onOpenManual = { navController.navigate("manual?prefill=") },
                    )
                }
                composable("plan") {
                    PlanScreen(
                        state = state,
                        viewModel = viewModel,
                        onOpenSettings = { navController.navigate("settings") },
                        onOpenTask = { id -> navController.navigate("task/$id") },
                        onOpenManual = { navController.navigate("manual?prefill=") },
                    )
                }
                composable("rhythm") {
                    RhythmScreen(state = state, viewModel = viewModel, onOpenSettings = { navController.navigate("settings") })
                }
                composable("inbox") {
                    InboxScreen(
                        state = state,
                        viewModel = viewModel,
                        onOpenSettings = { navController.navigate("settings") },
                        onOpenDraft = { id -> navController.navigate("draft/$id") },
                        onOpenTask = { id -> navController.navigate("task/$id") },
                        onOpenManual = { navController.navigate("manual?prefill=") },
                    )
                }
                composable("draft/{draftId}") { entry ->
                    val draftId = Uri.decode(entry.arguments?.getString("draftId").orEmpty())
                    DraftScreen(
                        state = state,
                        viewModel = viewModel,
                        draftId = draftId,
                        onBack = { navController.popBackStack() },
                        onOpenManual = { text ->
                            navController.navigate("manual?prefill=${Uri.encode(text.take(1200))}")
                        },
                        onOpenTask = { id -> navController.navigate("task/$id") },
                    )
                }
                composable("task/{taskId}") { entry ->
                    val taskId = Uri.decode(entry.arguments?.getString("taskId").orEmpty())
                    TaskDetailScreen(
                        state = state,
                        viewModel = viewModel,
                        taskId = taskId,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(
                    route = "manual?prefill={prefill}",
                    arguments = listOf(navArgument("prefill") { type = NavType.StringType; defaultValue = "" }),
                ) { entry ->
                    val prefill = entry.arguments?.getString("prefill").orEmpty()
                    ManualTaskScreen(
                        state = state,
                        viewModel = viewModel,
                        prefill = prefill,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("settings") {
                    SettingsScreen(
                        state = state,
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() },
                        onOpenDemoConsole = { showDemoConsole = true },
                    )
                }
            }
        }

        if (showDemoConsole) {
            DemoConsoleSheet(
                state = state,
                onDismiss = { showDemoConsole = false },
                onSetTime = { viewModel.setDemoTime(it) },
                onAddMeeting = {
                    viewModel.setDemoTime(15 * 60 + 40)
                    viewModel.addDemoMeeting()
                },
                onExtendMeeting = {
                    viewModel.setDemoTime(16 * 60 + 45)
                    viewModel.extendDemoMeetingTo1645()
                },
                onReset = { viewModel.resetDemo() },
            )
        }

        state.pendingReplan?.let { pending ->
            ReplanPreviewSheet(
                state = state,
                pending = pending,
                onToggle = viewModel::changeReplanSelection,
                onToggleBroader = viewModel::toggleBroaderAlternative,
                onApply = viewModel::applyPendingReplan,
                onDismiss = viewModel::dismissReplanPreview,
            )
        }
    }
}

@Composable
private fun AppBottomBar(currentRoute: String, onSelectTab: (String) -> Unit) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        tabs.forEach { tab ->
            NavigationBarItem(
                selected = currentRoute == tab.route,
                onClick = { if (currentRoute != tab.route) onSelectTab(tab.route) },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}
