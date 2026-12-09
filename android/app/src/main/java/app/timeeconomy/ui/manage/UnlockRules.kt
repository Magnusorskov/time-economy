package app.timeeconomy.ui.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.Work
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.IconBadge
import app.timeeconomy.ui.common.ListHint
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.night
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Hours per weekday are typed as text ("6:18" or "6.3"); the rules store minutes. Index 0 = Monday. */
data class UnlockRulesForm(
    val weekA: List<String> = List(7) { "" },
    val weekB: List<String> = List(7) { "" },
    val alternating: Boolean = false,
    val thisWeekIsB: Boolean = false,
    val productiveMinutes: String = "",
    val weeklyReset: Boolean = false,
) {
    companion object {
        fun from(r: Rules, today: LocalDate) = UnlockRulesForm(
            weekA = DayOfWeek.entries.map { formatHours(r.workMinutes[it] ?: 0) },
            weekB = DayOfWeek.entries.map { formatHours(r.workMinutesB[it] ?: 0) },
            alternating = r.weekAMonday != null,
            thisWeekIsB = r.isWeekB(today),
            productiveMinutes = r.productiveMinutesPerDay.toString(),
            weeklyReset = r.weeklyReset,
        )
    }
}

/** 378 -> "6:18"; 0 -> "". */
fun formatHours(minutes: Int): String = if (minutes <= 0) "" else "%d:%02d".format(minutes / 60, minutes % 60)

/** "6:18" or "6.3" (hours) -> minutes; blank = 0; null when it can't be read. */
fun parseHours(text: String): Int? {
    val t = text.trim()
    if (t.isEmpty()) return 0
    val parts = t.split(":")
    if (parts.size == 2) {
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return if (h in 0..24 && m in 0..59) h * 60 + m else null
    }
    return t.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..24.0 }?.let { Math.round(it * 60).toInt() }
}

private fun List<String>.toWeek(): Map<DayOfWeek, Int>? {
    val minutes = map { parseHours(it) ?: return null }
    return DayOfWeek.entries.zip(minutes).filter { it.second > 0 }.toMap()
}

data class UnlockRulesScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Null until the user edits something; then it holds the edited values. */
    val form: UnlockRulesForm? = null,
) {
    data class Data(val saved: Rules, val today: LocalDate)

    val shown: UnlockRulesForm? get() = form ?: data.data?.let { UnlockRulesForm.from(it.saved, it.today) }

    /** Total minutes of a week as typed, or null if a day can't be read. */
    fun total(week: List<String>): Int? = week.toWeek()?.values?.sum()

    val parsed: Rules?
        get() {
            val f = shown ?: return null
            val d = data.data ?: return null
            val productive = f.productiveMinutes.trim().toIntOrNull()?.takeIf { it in 0..1440 } ?: return null
            val weekA = f.weekA.toWeek() ?: return null
            val anchor = if (!f.alternating) null else {
                val monday = d.today.with(DayOfWeek.MONDAY)
                // Keep the saved anchor when it already gives this week the chosen letter.
                d.saved.weekAMonday?.takeIf { d.saved.isWeekB(d.today) == f.thisWeekIsB }
                    ?: if (f.thisWeekIsB) monday.plusWeeks(1) else monday
            }
            return d.saved.copy(
                workMinutes = weekA,
                weekAMonday = anchor,
                workMinutesB = if (f.alternating) f.weekB.toWeek() ?: return null else d.saved.workMinutesB,
                productiveMinutesPerDay = productive,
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
        UnlockRulesScreenState(Resource.success(UnlockRulesScreenState.Data(rules, LocalDate.now())), f)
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
            val colors = MaterialTheme.colorScheme
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ListHint(
                    "Rewards stay locked each day until the work and productive time below are logged. " +
                        "The work break (focus windows) is always allowed.",
                )
                AppCard(ScreenPadding) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconBadge(Icons.Default.Work, colors.earn)
                            Text("Work", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "Hours per day, logged with activities marked as work. Type 6:18 or 6.3. " +
                                "Extra work counts toward later days of the same week.",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Alternating weeks (A/B)", Modifier.weight(1f))
                            Switch(checked = form.alternating, onCheckedChange = { change(form.copy(alternating = it)) })
                        }
                        if (form.alternating) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("This week is", Modifier.weight(1f))
                                FilterChip(selected = !form.thisWeekIsB, onClick = { change(form.copy(thisWeekIsB = false)) }, label = { Text("Week A") })
                                FilterChip(selected = form.thisWeekIsB, onClick = { change(form.copy(thisWeekIsB = true)) }, label = { Text("Week B") })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(48.dp))
                            Text(if (form.alternating) "Week A" else "Every week", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            if (form.alternating) Text("Week B", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        }
                        DayOfWeek.entries.forEachIndexed { i, d ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()), Modifier.width(48.dp))
                                HoursField(form.weekA[i], Modifier.weight(1f)) { v -> change(form.copy(weekA = form.weekA.toMutableList().also { it[i] = v })) }
                                if (form.alternating) {
                                    HoursField(form.weekB[i], Modifier.weight(1f)) { v -> change(form.copy(weekB = form.weekB.toMutableList().also { it[i] = v })) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Week", Modifier.width(48.dp), style = MaterialTheme.typography.labelLarge)
                            Text(state.total(form.weekA)?.let(::formatHours)?.ifEmpty { "0:00" } ?: "–", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            if (form.alternating) {
                                Text(state.total(form.weekB)?.let(::formatHours)?.ifEmpty { "0:00" } ?: "–", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                AppCard(ScreenPadding) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconBadge(Icons.Default.Bolt, colors.earn)
                            Text("Productive time", style = MaterialTheme.typography.titleMedium)
                        }
                        OutlinedTextField(
                            value = form.productiveMinutes, onValueChange = { change(form.copy(productiveMinutes = it)) },
                            label = { Text("Minutes per day") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            supportingText = { Text("Any activity that earns points and isn't work") },
                        )
                    }
                }
                AppCard(ScreenPadding) {
                    CardRow("Points expire every Monday", "Save up during the week, spend on the weekend", Icons.Default.EventRepeat, colors.night) {
                        Switch(checked = form.weeklyReset, onCheckedChange = { change(form.copy(weeklyReset = it)) })
                    }
                }
                Column(ScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.form != null && state.parsed == null) Text("Check the numbers above", color = MaterialTheme.colorScheme.error)
                Button(enabled = state.canSave, onClick = { onEvent(UnlockRulesEvent.Save) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Save")
                }
                }
            }
        }
    }
}

@Composable
private fun HoursField(value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, modifier = modifier,
        placeholder = { Text("0:00") }, isError = parseHours(value) == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}
