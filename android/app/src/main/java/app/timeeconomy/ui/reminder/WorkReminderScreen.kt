package app.timeeconomy.ui.reminder

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.timeeconomy.core.WorkReminderSettings
import app.timeeconomy.data.WorkReminderRepository
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.BackTopBar
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.TimeField
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

sealed class WorkReminderEvent {
    data class SetEnabled(val enabled: Boolean) : WorkReminderEvent()
    data class SetTime(val minuteOfDay: Int) : WorkReminderEvent()
}

sealed class WorkReminderNavIntent {
    data object GoBack : WorkReminderNavIntent()
}

@HiltViewModel
class WorkReminderViewModel @Inject constructor(private val repository: WorkReminderRepository) : ViewModel() {
    val state: StateFlow<WorkReminderSettings> = repository.settings

    fun onEvent(event: WorkReminderEvent) {
        when (event) {
            is WorkReminderEvent.SetEnabled -> repository.update { it.copy(enabled = event.enabled) }
            is WorkReminderEvent.SetTime -> repository.update { it.copy(minuteOfDay = event.minuteOfDay) }
        }
    }
}

@Composable
fun WorkReminderScreen(viewModel: WorkReminderViewModel = hiltViewModel(), onNavigate: (WorkReminderNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    WorkReminderContent(state, viewModel::onEvent, onNavigate)
}

@Composable
fun WorkReminderContent(s: WorkReminderSettings, onEvent: (WorkReminderEvent) -> Unit, onNavigate: (WorkReminderNavIntent) -> Unit) {
    Scaffold(topBar = { BackTopBar("Work reminder") { onNavigate(WorkReminderNavIntent.GoBack) } }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 32.dp)) {
            AppCard(ScreenPadding) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Ask to start work", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Switch(checked = s.enabled, onCheckedChange = { onEvent(WorkReminderEvent.SetEnabled(it)) })
                }
                if (s.enabled) {
                    RowDivider(inset = 16.dp)
                    TimeField(
                        text = "%02d:%02d".format(s.minuteOfDay / 60, s.minuteOfDay % 60),
                        minutes = s.minuteOfDay,
                        onPick = { onEvent(WorkReminderEvent.SetTime(it)) },
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        label = "Workday starts",
                    )
                }
            }
        }
    }
}
