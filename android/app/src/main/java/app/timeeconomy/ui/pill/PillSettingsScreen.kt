package app.timeeconomy.ui.pill

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.timeeconomy.blocker.Haptics
import app.timeeconomy.core.PillMode
import app.timeeconomy.core.PillSettings
import app.timeeconomy.core.PillVibration
import app.timeeconomy.data.PillSettingsRepository
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.BackTopBar
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.SectionTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

sealed class PillSettingsEvent {
    data class Change(val change: (PillSettings) -> PillSettings) : PillSettingsEvent()
    data object TestVibration : PillSettingsEvent()
}

sealed class PillSettingsNavIntent {
    data object GoBack : PillSettingsNavIntent()
}

@HiltViewModel
class PillSettingsViewModel @Inject constructor(private val repository: PillSettingsRepository) : ViewModel() {
    val state: StateFlow<PillSettings> = repository.settings

    fun onEvent(event: PillSettingsEvent, context: android.content.Context) {
        when (event) {
            is PillSettingsEvent.Change -> repository.update(event.change)
            PillSettingsEvent.TestVibration -> Haptics.play(context, repository.settings.value.vibration)
        }
    }
}

@Composable
fun PillSettingsScreen(viewModel: PillSettingsViewModel = hiltViewModel(), onNavigate: (PillSettingsNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    PillSettingsContent(state, { viewModel.onEvent(it, context) }, onNavigate)
}

private val MARK_CHOICES = listOf(1, 2, 3, 5, 10, 15)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PillSettingsContent(s: PillSettings, onEvent: (PillSettingsEvent) -> Unit, onNavigate: (PillSettingsNavIntent) -> Unit) {
    fun change(f: (PillSettings) -> PillSettings) = onEvent(PillSettingsEvent.Change(f))
    Scaffold(topBar = { BackTopBar("Time-left pill") { onNavigate(PillSettingsNavIntent.GoBack) } }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            SectionTitle("Show")
            SingleChoiceSegmentedButtonRow(ScreenPadding.fillMaxWidth()) {
                val modes = listOf(PillMode.OFF to "Off", PillMode.FLASH to "Flash", PillMode.ALWAYS to "Always")
                modes.forEachIndexed { i, (mode, label) ->
                    SegmentedButton(
                        selected = s.mode == mode,
                        onClick = { change { it.copy(mode = mode) } },
                        shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                    ) { Text(label) }
                }
            }
            if (s.mode == PillMode.FLASH) {
                SectionTitle("Flash")
                AppCard(ScreenPadding) {
                    Stepper("Every", s.everyMinutes, if (s.everyMinutes == 0) "Never" else "${s.everyMinutes} min", 0..60, step = 5) { v ->
                        change { it.copy(everyMinutes = v) }
                    }
                    RowDivider(inset = 16.dp)
                    Stepper("For", s.flashSeconds, "${s.flashSeconds} s", 1..10) { v -> change { it.copy(flashSeconds = v) } }
                    RowDivider(inset = 16.dp)
                    Stepper("Last", s.finalSeconds, "${s.finalSeconds} s", 0..60, step = 5) { v -> change { it.copy(finalSeconds = v) } }
                }
                SectionTitle("Also at")
                FlowRow(ScreenPadding.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MARK_CHOICES.forEach { m ->
                        val on = m in s.marksMinutes
                        FilterChip(
                            selected = on,
                            onClick = { change { it.copy(marksMinutes = (if (on) it.marksMinutes - m else it.marksMinutes + m).sortedDescending()) } },
                            label = { Text("$m min") },
                        )
                    }
                }
            }
            SectionTitle("Vibration")
            SingleChoiceSegmentedButtonRow(ScreenPadding.fillMaxWidth()) {
                val levels = listOf(PillVibration.OFF to "Off", PillVibration.SOFT to "Soft", PillVibration.MEDIUM to "Medium", PillVibration.STRONG to "Strong")
                levels.forEachIndexed { i, (level, label) ->
                    SegmentedButton(
                        selected = s.vibration == level,
                        onClick = { change { it.copy(vibration = level) } },
                        shape = SegmentedButtonDefaults.itemShape(i, levels.size),
                    ) { Text(label) }
                }
            }
            FilledTonalButton(
                onClick = { onEvent(PillSettingsEvent.TestVibration) },
                enabled = s.vibration != PillVibration.OFF,
                modifier = ScreenPadding.padding(top = 12.dp),
            ) { Text("Test") }
        }
    }
}

/** A labelled value with − and + buttons. */
@Composable
private fun Stepper(title: String, value: Int, text: String, range: IntRange, step: Int = 1, onChange: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        FilledTonalIconButton(onClick = { onChange((value - step).coerceIn(range)) }, enabled = value > range.first) {
            Icon(Icons.Default.Remove, contentDescription = "Less")
        }
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 64.dp))
        FilledTonalIconButton(onClick = { onChange((value + step).coerceIn(range)) }, enabled = value < range.last) {
            Icon(Icons.Default.Add, contentDescription = "More")
        }
    }
}
