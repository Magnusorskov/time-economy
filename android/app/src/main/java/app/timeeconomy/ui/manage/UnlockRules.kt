package app.timeeconomy.ui.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.core.Rules
import app.timeeconomy.data.ConfigRepository
import app.timeeconomy.ui.common.BackTopBar
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Hours are typed as text so "7.5" works; the rules store minutes. */
data class UnlockRulesForm(
    val workHoursPerDay: String = "",
    val workHoursPerWeek: String = "",
    val workDays: Set<DayOfWeek> = emptySet(),
    val productiveMinutes: String = "",
    val weeklyReset: Boolean = false,
) {
    companion object {
        fun from(r: Rules) = UnlockRulesForm(
            workHoursPerDay = hours(r.workMinutesPerDay),
            workHoursPerWeek = hours(r.workMinutesPerWeek),
            workDays = r.workDays,
            productiveMinutes = r.productiveMinutesPerDay.toString(),
            weeklyReset = r.weeklyReset,
        )

        private fun hours(minutes: Int) = (minutes / 60.0).toBigDecimal().stripTrailingZeros().toPlainString()
    }
}

private fun String.hoursToMinutes(): Int? =
    trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..168.0 }?.let { Math.round(it * 60).toInt() }

data class UnlockRulesScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Null until the user edits something; then it holds the edited values. */
    val form: UnlockRulesForm? = null,
) {
    data class Data(val saved: Rules)

    val shown: UnlockRulesForm? get() = form ?: data.data?.saved?.let(UnlockRulesForm::from)

    val parsed: Rules?
        get() {
            val f = shown ?: return null
            return Rules(
                workMinutesPerDay = f.workHoursPerDay.hoursToMinutes() ?: return null,
                workMinutesPerWeek = f.workHoursPerWeek.hoursToMinutes() ?: return null,
                workDays = f.workDays,
                productiveMinutesPerDay = f.productiveMinutes.trim().toIntOrNull()?.takeIf { it in 0..1440 } ?: return null,
                weeklyReset = f.weeklyReset,
            )
        }

    val canSave: Boolean get() = form != null && parsed != null && parsed != data.data?.saved
}

sealed class UnlockRulesEvent {
    data class FormChanged(val form: UnlockRulesForm) : UnlockRulesEvent()
    data object Save : UnlockRulesEvent()
}

sealed class UnlockRulesNavIntent {
    data object GoBack : UnlockRulesNavIntent()
}

@HiltViewModel
class UnlockRulesViewModel @Inject constructor(private val repo: ConfigRepository) : ViewModel() {
    private val form = MutableStateFlow<UnlockRulesForm?>(null)

    val state: StateFlow<UnlockRulesScreenState> = combine(repo.rules, form) { rules, f ->
        UnlockRulesScreenState(Resource.success(UnlockRulesScreenState.Data(rules)), f)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UnlockRulesScreenState())

    fun onEvent(event: UnlockRulesEvent) {
        when (event) {
            is UnlockRulesEvent.FormChanged -> form.value = event.form
            UnlockRulesEvent.Save -> {
                val rules = state.value.parsed ?: return
                viewModelScope.launch {
                    repo.save(rules)
                    form.value = null
                }
            }
        }
    }
}

@Composable
fun UnlockRulesScreen(viewModel: UnlockRulesViewModel = hiltViewModel(), onNavigate: (UnlockRulesNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    UnlockRulesScreenContent(state, viewModel::onEvent, onNavigate)
}

@Composable
fun UnlockRulesScreenContent(
    state: UnlockRulesScreenState,
    onEvent: (UnlockRulesEvent) -> Unit,
    onNavigate: (UnlockRulesNavIntent) -> Unit,
) {
    Scaffold(topBar = { BackTopBar("Unlock rules") { onNavigate(UnlockRulesNavIntent.GoBack) } }) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { _ ->
            val form = state.shown ?: return@ScreenResourceNotNull
            val change = { f: UnlockRulesForm -> onEvent(UnlockRulesEvent.FormChanged(f)) }
            Column(
                Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Rewards stay locked each day until the work and productive time below are logged. " +
                        "The work break (focus windows) is always allowed.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = form.workHoursPerDay, onValueChange = { change(form.copy(workHoursPerDay = it)) },
                    label = { Text("Work hours per work day") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { Text("Logged with activities marked as work. 0 = no work needed") },
                )
                OutlinedTextField(
                    value = form.workHoursPerWeek, onValueChange = { change(form.copy(workHoursPerWeek = it)) },
                    label = { Text("Work hours per week") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { Text("Once reached (Mon–Sun), the daily work need is skipped. 0 = off") },
                )
                Text("Work days", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DayOfWeek.entries.forEach { d ->
                        FilterChip(
                            selected = d in form.workDays,
                            onClick = { change(form.copy(workDays = if (d in form.workDays) form.workDays - d else form.workDays + d)) },
                            label = { Text(d.getDisplayName(TextStyle.NARROW, Locale.getDefault())) },
                        )
                    }
                }
                OutlinedTextField(
                    value = form.productiveMinutes, onValueChange = { change(form.copy(productiveMinutes = it)) },
                    label = { Text("Productive minutes per day") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text("Any activity that earns points and isn't work") },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Points expire every Monday")
                        Text("Save up during the week, spend on the weekend", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = form.weeklyReset, onCheckedChange = { change(form.copy(weeklyReset = it)) })
                }
                if (state.form != null && state.parsed == null) Text("Check the numbers above", color = MaterialTheme.colorScheme.error)
                Button(enabled = state.canSave, onClick = { onEvent(UnlockRulesEvent.Save) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Save")
                }
            }
        }
    }
}
