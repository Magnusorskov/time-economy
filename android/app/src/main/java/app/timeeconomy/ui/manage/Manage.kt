package app.timeeconomy.ui.manage

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageScreenContent(state: ManageScreenState, onNavigate: (ManageNavIntent) -> Unit) {
    Column {
        TopAppBar(title = { Text("Manage") })
        ScreenResourceNotNull(state.data) { _ ->
            Column {
                val locked = false
                Entry(Icons.Default.Code, "Activities", "What earns points, and how many per minute", locked) { onNavigate(ManageNavIntent.Activities) }
                Entry(Icons.Default.CardGiftcard, "Rewards", "What costs points, and which apps and sites", locked) { onNavigate(ManageNavIntent.Rewards) }
                Entry(Icons.Default.Today, "Daily free grants", "Free minutes each day for chosen rewards", locked) { onNavigate(ManageNavIntent.Grants) }
                Entry(Icons.Default.LockClock, "Unlock rules", "Work and productive time first, weekly reset", locked) { onNavigate(ManageNavIntent.UnlockRules) }
                Entry(Icons.Default.Schedule, "Schedules", "Sleep blackouts and focus window caps", locked) { onNavigate(ManageNavIntent.Schedules) }
                Entry(Icons.Default.Insights, "Block suggestions", "Your most-used apps that aren't rewards yet", locked) { onNavigate(ManageNavIntent.Suggestions) }
                Entry(Icons.Default.Shield, "Blocking & protection", "Setup, strict mode and emergency unlock", false) { onNavigate(ManageNavIntent.Protection) }
                Entry(Icons.Default.CloudSync, "Sync account", "Keep your phone and Mac in step", false) { onNavigate(ManageNavIntent.Account) }
            }
        }
    }
}

@Composable
private fun Entry(icon: ImageVector, title: String, subtitle: String, locked: Boolean, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.alpha(if (locked) 0.4f else 1f).clickable(enabled = !locked, onClick = onClick),
        leadingContent = { Icon(icon, contentDescription = null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
    )
}
