package app.timeeconomy

import android.Manifest
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutHorizontally
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import app.timeeconomy.ui.account.AccountScreen
import app.timeeconomy.ui.common.TimeEconomyTheme
import app.timeeconomy.ui.common.isDark
import app.timeeconomy.ui.dashboard.DashboardNavIntent
import app.timeeconomy.ui.dashboard.DashboardScreen
import app.timeeconomy.ui.history.HistoryScreen
import app.timeeconomy.ui.manage.ActivitiesScreen
import app.timeeconomy.ui.manage.GrantsScreen
import app.timeeconomy.ui.manage.ManageNavIntent
import app.timeeconomy.ui.manage.UnlockRulesScreen
import app.timeeconomy.ui.manage.SuggestionsNavIntent
import app.timeeconomy.ui.manage.SuggestionsScreen
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.timeeconomy.ui.manage.ManageScreen
import app.timeeconomy.ui.manage.RewardsScreen
import app.timeeconomy.ui.protection.ProtectionScreen
import app.timeeconomy.ui.schedules.SchedulesScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.timeeconomy.data.AppearanceRepository
import app.timeeconomy.ui.appearance.AppearanceScreen

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var appearanceRepository: AppearanceRepository

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            val appearance by appearanceRepository.appearance.collectAsStateWithLifecycle()
            // Status bar icons follow the app's light/dark choice, not the system's.
            val dark = isDark(appearance)
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            TimeEconomyTheme(appearance) { AppNavigation() }
        }
    }
}

private object Routes {
    const val DASHBOARD = "dashboard"
    const val HISTORY = "history"
    const val STATS = "stats"
    const val MANAGE = "manage"
    const val ACTIVITIES = "manage/activities"
    const val REWARDS = "manage/rewards"
    const val GRANTS = "manage/grants"
    const val UNLOCK_RULES = "manage/rules"
    const val SUGGESTIONS = "manage/suggestions"
    const val SCHEDULES = "manage/schedules"
    const val PROTECTION = "manage/protection"
    const val ACCOUNT = "manage/account"
    const val APPEARANCE = "manage/appearance"
    const val PILL = "manage/pill"
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.DASHBOARD, "Today", Icons.Default.Home),
    Tab(Routes.HISTORY, "History", Icons.Default.History),
    Tab(Routes.STATS, "Stats", Icons.Default.BarChart),
    Tab(Routes.MANAGE, "Settings", Icons.Default.Tune),
)

@Composable
private fun AppNavigation() {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route

    // Back by a tap (a Back arrow, the Today tab) is instant, like all other navigation. Only the
    // back gesture shows a peek, which follows the finger and snaps back if let go early.
    val instantBack = remember { object { var on = false } }
    fun popNow(pop: () -> Unit) {
        instantBack.on = true
        pop()
    }
    // Reset once the pop is done: the page change is worked out after this effect runs.
    LaunchedEffect(backStack) {
        kotlinx.coroutines.delay(500)
        instantBack.on = false
    }

    // Tabs always open on their front page: a sub-screen left behind (e.g. in Settings) isn't kept.
    fun selectTab(route: String) {
        val start = nav.graph.findStartDestination().id
        // Back to Today: pop to the existing entry. Navigating to it again left it stopped
        // (stale state, taps ignored).
        if (route == Routes.DASHBOARD) {
            popNow { nav.popBackStack(start, inclusive = false) }
            return
        }
        nav.navigate(route) {
            popUpTo(start)
            launchSingleTop = true
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route || (tab.route == Routes.MANAGE && current?.startsWith("manage/") == true),
                        onClick = { selectTab(tab.route) },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        // Only the bottom bar is padded here: each screen handles the status bar itself.
        NavHost(nav, startDestination = Routes.DASHBOARD, modifier = Modifier
                .padding(bottom = padding.calculateBottomPadding())
                .consumeWindowInsets(PaddingValues(bottom = padding.calculateBottomPadding())),
            // No animations between pages. The back gesture (predictive back) slides the page
            // away under the finger, showing the one behind it.
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = {
                if (instantBack.on) ExitTransition.None
                else slideOutHorizontally { it } + scaleOut(targetScale = 0.9f)
            },
        ) {
            composable(Routes.DASHBOARD) {
                val context = androidx.compose.ui.platform.LocalContext.current
                DashboardScreen(onNavigate = { intent ->
                    when (intent) {
                        DashboardNavIntent.OpenManage -> selectTab(Routes.MANAGE)
                        DashboardNavIntent.OpenBlockerSettings -> runCatching {
                            context.startActivity(app.timeeconomy.blocker.DeviceStatus(context).blockerSettingsIntent())
                        }
                    }
                })
            }
            composable(Routes.HISTORY) { HistoryScreen() }
            composable(Routes.STATS) { app.timeeconomy.ui.stats.StatsScreen() }
            composable(Routes.MANAGE) {
                ManageScreen(onNavigate = { intent ->
                    nav.navigate(
                        when (intent) {
                            ManageNavIntent.Activities -> Routes.ACTIVITIES
                            ManageNavIntent.Rewards -> Routes.REWARDS
                            ManageNavIntent.Grants -> Routes.GRANTS
                            ManageNavIntent.UnlockRules -> Routes.UNLOCK_RULES
                            ManageNavIntent.Suggestions -> Routes.SUGGESTIONS
                            ManageNavIntent.Schedules -> Routes.SCHEDULES
                            ManageNavIntent.Protection -> Routes.PROTECTION
                            ManageNavIntent.Account -> Routes.ACCOUNT
                            ManageNavIntent.Appearance -> Routes.APPEARANCE
                            ManageNavIntent.Pill -> Routes.PILL
                        },
                    )
                })
            }
            composable(Routes.ACTIVITIES) { ActivitiesScreen(onNavigate = { popNow { nav.popBackStack() } }) }
            composable(Routes.REWARDS) { RewardsScreen(onNavigate = { popNow { nav.popBackStack() } }) }
            composable(Routes.GRANTS) { GrantsScreen(onNavigate = { popNow { nav.popBackStack() } }) }
            composable(Routes.UNLOCK_RULES) { UnlockRulesScreen(onNavigate = { popNow { nav.popBackStack() } }) }
            composable(Routes.SUGGESTIONS) {
                val context = LocalContext.current
                SuggestionsScreen(onNavigate = { intent ->
                    when (intent) {
                        SuggestionsNavIntent.GoBack -> popNow { nav.popBackStack() }
                        SuggestionsNavIntent.OpenUsageAccess -> {
                            // Straight to this app's toggle where supported (let through strict mode for this visit).
                            app.timeeconomy.blocker.UsageAccessPass.grant()
                            val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            runCatching { context.startActivity(direct) }
                                .onFailure { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                        }
                    }
                })
            }
            composable(Routes.SCHEDULES) { SchedulesScreen(onNavigate = { popNow { nav.popBackStack() } }) }
            composable(Routes.PROTECTION) { ProtectionScreen(onNavigate = { popNow { nav.popBackStack() } }) }
            composable(Routes.ACCOUNT) { AccountScreen(onNavigate = { popNow { nav.popBackStack() } }) }
            composable(Routes.APPEARANCE) { AppearanceScreen(onNavigate = { popNow { nav.popBackStack() } }) }
            composable(Routes.PILL) { app.timeeconomy.ui.pill.PillSettingsScreen(onNavigate = { popNow { nav.popBackStack() } }) }
        }
    }
}
