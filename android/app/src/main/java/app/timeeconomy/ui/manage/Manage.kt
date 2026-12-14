package app.timeeconomy.ui.manage

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.PageHeader
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.SectionTitle
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.spend
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.LockClock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.lifecycle.viewModelScope
import app.timeeconomy.BuildConfig
import app.timeeconomy.data.SessionRepository
import kotlinx.coroutines.launch
import app.timeeconomy.data.sync.SupabaseApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.StateFlow

/** The settings menu. Strict mode only guards the blockers, so settings are always editable. */
data class ManageScreenState(
    val data: Resource<Unit> = Resource.success(Unit),
    /**
     * Debug builds show a tool that adds test points, but only while signed out: test points never
     * sync, so on a synced account they would make this phone's balance differ from the other devices.
     */
    val devTools: Boolean = false,
)

sealed class ManageEvent {
    data class AddTestPoints(val points: Int) : ManageEvent()
}

sealed class ManageNavIntent {
    data object Activities : ManageNavIntent()
    data object Rewards : ManageNavIntent()
    data object Grants : ManageNavIntent()
    data object UnlockRules : ManageNavIntent()
    data object Suggestions : ManageNavIntent()
    data object Schedules : ManageNavIntent()
    data object Protection : ManageNavIntent()
    data object Account : ManageNavIntent()
    data object Appearance : ManageNavIntent()
    data object Pill : ManageNavIntent()
    data object WorkReminder : ManageNavIntent()
}

@HiltViewModel
class ManageViewModel @Inject constructor(
    private val sessions: SessionRepository,
    private val api: SupabaseApi,
) : ViewModel() {
    val state: StateFlow<ManageScreenState> = api.account
        .map { ManageScreenState(devTools = BuildConfig.DEBUG && it == null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ManageScreenState())

    fun onEvent(event: ManageEvent) {
        when (event) {
            is ManageEvent.AddTestPoints -> if (BuildConfig.DEBUG && api.account.value == null) {
                viewModelScope.launch { sessions.addTestPoints(event.points) }
            }
        }
    }
}

@Composable
fun ManageScreen(viewModel: ManageViewModel = hiltViewModel(), onNavigate: (ManageNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ManageScreenContent(state, viewModel::onEvent, onNavigate)
}

@Composable
fun ManageScreenContent(state: ManageScreenState, onEvent: (ManageEvent) -> Unit, onNavigate: (ManageNavIntent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Content scrolls under nothing: it stops at the status bar.
    Column(Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        PageHeader("Settings")
        ScreenResourceNotNull(state.data) { _ ->
            Column {
                SectionTitle("Economy")
                AppCard(ScreenPadding) {
                    CardRow("Activities", icon = Icons.Default.Code, tint = colors.earn, onClick = { onNavigate(ManageNavIntent.Activities) }) { Chevron() }
                    RowDivider()
                    CardRow("Rewards", icon = Icons.Default.CardGiftcard, tint = colors.spend, onClick = { onNavigate(ManageNavIntent.Rewards) }) { Chevron() }
                    RowDivider()
                    CardRow("Daily allowances", icon = Icons.Default.Today, tint = colors.spend, onClick = { onNavigate(ManageNavIntent.Grants) }) { Chevron() }
                    RowDivider()
                    CardRow("Unlock rules", icon = Icons.Default.LockClock, tint = colors.night, onClick = { onNavigate(ManageNavIntent.UnlockRules) }) { Chevron() }
                    RowDivider()
                    CardRow("Work reminder", icon = Icons.Default.NotificationsActive, tint = colors.earn, onClick = { onNavigate(ManageNavIntent.WorkReminder) }) { Chevron() }
                }
                SectionTitle("Blocking")
                AppCard(ScreenPadding) {
                    CardRow("Sleep", icon = Icons.Default.Schedule, tint = colors.night, onClick = { onNavigate(ManageNavIntent.Schedules) }) { Chevron() }
                    RowDivider()
                    CardRow("Block suggestions", icon = Icons.Default.Insights, tint = colors.night, onClick = { onNavigate(ManageNavIntent.Suggestions) }) { Chevron() }
                    RowDivider()
                    CardRow("Blocking & protection", icon = Icons.Default.Shield, tint = colors.night, onClick = { onNavigate(ManageNavIntent.Protection) }) { Chevron() }
                    RowDivider()
                    CardRow("Time-left pill", icon = Icons.Default.Timer, tint = colors.spend, onClick = { onNavigate(ManageNavIntent.Pill) }) { Chevron() }
                }
                SectionTitle("App")
                AppCard(ScreenPadding) {
                    CardRow("Appearance", icon = Icons.Default.Palette, tint = colors.earn, onClick = { onNavigate(ManageNavIntent.Appearance) }) { Chevron() }
                    RowDivider()
                    CardRow("Account & sync", icon = Icons.Default.CloudSync, tint = colors.onSurfaceVariant, onClick = { onNavigate(ManageNavIntent.Account) }) { Chevron() }
                }
                if (state.devTools) {
                    SectionTitle("Developer")
                    AppCard(ScreenPadding) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Add test points", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Only in test builds while signed out. Stays on this phone and shows in History as Test points.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(10, 100, 1000).forEach { p ->
                                    OutlinedButton(onClick = { onEvent(ManageEvent.AddTestPoints(p)) }) { Text("+$p") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Chevron() {
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
