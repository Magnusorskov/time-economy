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
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.LockClock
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The settings menu. Strict mode only guards the blockers, so settings are always editable. */
data class ManageScreenState(val data: Resource<Unit> = Resource.success(Unit))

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
}

@HiltViewModel
class ManageViewModel @Inject constructor() : ViewModel() {
    val state: StateFlow<ManageScreenState> = MutableStateFlow(ManageScreenState())
}

@Composable
fun ManageScreen(viewModel: ManageViewModel = hiltViewModel(), onNavigate: (ManageNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ManageScreenContent(state, onNavigate)
}

@Composable
fun ManageScreenContent(state: ManageScreenState, onNavigate: (ManageNavIntent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Content scrolls under nothing: it stops at the status bar.
    Column(Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        PageHeader("Manage", overline = "Settings")
        ScreenResourceNotNull(state.data) { _ ->
            Column {
                SectionTitle("Economy")
                AppCard(ScreenPadding) {
                    CardRow("Activities", "What earns points, and how many per minute", Icons.Default.Code, colors.earn, onClick = { onNavigate(ManageNavIntent.Activities) }) { Chevron() }
                    RowDivider()
                    CardRow("Rewards", "What costs points, and which apps and sites", Icons.Default.CardGiftcard, colors.spend, onClick = { onNavigate(ManageNavIntent.Rewards) }) { Chevron() }
                    RowDivider()
                    CardRow("Daily free grants", "Free minutes each day for chosen rewards", Icons.Default.Today, colors.spend, onClick = { onNavigate(ManageNavIntent.Grants) }) { Chevron() }
                    RowDivider()
                    CardRow("Unlock rules", "Work and productive time first, weekly reset", Icons.Default.LockClock, colors.night, onClick = { onNavigate(ManageNavIntent.UnlockRules) }) { Chevron() }
                }
                SectionTitle("Blocking")
                AppCard(ScreenPadding) {
                    CardRow("Schedules", "Bedtime blackouts and focus window caps", Icons.Default.Schedule, colors.night, onClick = { onNavigate(ManageNavIntent.Schedules) }) { Chevron() }
                    RowDivider()
                    CardRow("Block suggestions", "Your most-used apps that aren't rewards yet", Icons.Default.Insights, colors.night, onClick = { onNavigate(ManageNavIntent.Suggestions) }) { Chevron() }
                    RowDivider()
                    CardRow("Blocking & protection", "Setup, strict mode and emergency unlock", Icons.Default.Shield, colors.night, onClick = { onNavigate(ManageNavIntent.Protection) }) { Chevron() }
                }
                SectionTitle("App")
                AppCard(ScreenPadding) {
                    CardRow("Appearance", "Colour theme, light and dark", Icons.Default.Palette, colors.earn, onClick = { onNavigate(ManageNavIntent.Appearance) }) { Chevron() }
                    RowDivider()
                    CardRow("Sync account", "Keep your phone and Mac in step", Icons.Default.CloudSync, colors.onSurfaceVariant, onClick = { onNavigate(ManageNavIntent.Account) }) { Chevron() }
                }
            }
        }
    }
}

@Composable
private fun Chevron() {
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
