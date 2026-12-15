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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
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
import app.timeeconomy.core.Hours
import app.timeeconomy.core.Rules
import app.timeeconomy.core.WorkReminderSettings
import app.timeeconomy.data.WorkReminderRepository
import app.timeeconomy.data.ConfigRepository
import app.timeeconomy.ui.common.BackTopBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Coffee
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
    /** Work break length in minutes ("0" or blank = no break button). */
    val breakMinutes: String = "",
    /** Each rule's switch. Off = the rule's value is saved as 0 (the typed values are kept while editing). */
    val workOn: Boolean = true,
    val productiveOn: Boolean = true,
    val breakOn: Boolean = true,
    /** When each weekday's work starts ("08:30", blank = not set), for the "Start work?" reminder. Phone only. */
    val starts: List<String> = List(7) { "" },
    val remind: Boolean = true,
) {
    companion object {
        fun from(r: Rules, today: LocalDate, reminder: WorkReminderSettings = WorkReminderSettings(), remembered: RememberedWork? = null): UnlockRulesForm {
            val workOn = r.workMinutes.values.any { it > 0 } || r.workMinutesB.values.any { it > 0 }
            // With Work switched off, the hours it had before come back when it's switched on.
            val old = remembered?.takeIf { !workOn }
            return UnlockRulesForm(
            weekA = old?.weekA ?: DayOfWeek.entries.map { formatHours(r.workMinutes[it] ?: 0) },
            weekB = old?.weekB ?: DayOfWeek.entries.map { formatHours(r.workMinutesB[it] ?: 0) },
            alternating = old?.alternating ?: (r.weekAMonday != null),
            thisWeekIsB = r.isWeekB(today),
            weeklyReset = r.weeklyReset,
            breakMinutes = r.breakMinutes.takeIf { it > 0 }?.toString() ?: "30",
            productiveMinutes = r.productiveMinutesPerDay.takeIf { it > 0 }?.toString() ?: "30",
            workOn = workOn,
            productiveOn = r.productiveMinutesPerDay > 0,
            breakOn = r.breakMinutes > 0,
            starts = DayOfWeek.entries.map { d -> reminder.starts[d]?.let(::formatClockTime) ?: "" },
            remind = reminder.enabled,
        )
        }
    }
}

/** Work hours as typed before Work was switched off, kept on this device. Index 0 = Monday. */
data class RememberedWork(val weekA: List<String>, val weekB: List<String>, val alternating: Boolean) {
    fun encode(): String = (weekA + weekB + listOf(if (alternating) "1" else "0")).joinToString("|")

    companion object {
        fun decode(text: String?): RememberedWork? {
            val parts = text?.split("|") ?: return null
            if (parts.size != 15) return null
            return RememberedWork(parts.subList(0, 7), parts.subList(7, 14), parts[14] == "1")
        }
    }
}

/** Switching Work on with no hours typed starts from 7:30 Monday to Friday, so nothing has to be retyped. */
fun UnlockRulesForm.withWork(on: Boolean): UnlockRulesForm {
    if (!on) return copy(workOn = false)
    val empty = weekA.all { (parseHours(it) ?: 0) == 0 }
    val seed = List(7) { if (it < 5) formatHours(450) else "" }
    return copy(workOn = true, weekA = if (empty) seed else weekA, weekB = if (empty) seed else weekB)
}

fun formatHours(minutes: Int): String = Hours.format(minutes)

fun formatClockTime(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)

private fun parseClockTime(text: String): Int? {
    val (h, m) = text.trim().split(":").takeIf { it.size == 2 }?.map { it.toIntOrNull() ?: return null } ?: return null
    return if (h in 0..23 && m in 0..59) h * 60 + m else null
}

fun parseHours(text: String): Int? = Hours.parse(text)

private fun List<String>.toWeek(): Map<DayOfWeek, Int>? {
    val minutes = map { parseHours(it) ?: return null }
    return DayOfWeek.entries.zip(minutes).filter { it.second > 0 }.toMap()
}

data class UnlockRulesScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Null until the user edits something; then it holds the edited values. */
    val form: UnlockRulesForm? = null,
    /** Shown once as a snackbar, e.g. after saving. */
    val message: String? = null,
) {
    data class Data(
        val saved: Rules,
        val today: LocalDate,
        val reminder: WorkReminderSettings = WorkReminderSettings(),
        val remembered: RememberedWork? = null,
    )

    val shown: UnlockRulesForm? get() = form ?: data.data?.let { UnlockRulesForm.from(it.saved, it.today, it.reminder, it.remembered) }

    /** The reminder as edited: on/off and the start time of each weekday that has one. */
    val parsedReminder: WorkReminderSettings?
        get() {
            val f = shown ?: return null
            val starts = DayOfWeek.entries.zip(f.starts)
                .filter { it.second.isNotBlank() }
                .associate { (d, t) -> d to (parseClockTime(t) ?: return null) }
            return WorkReminderSettings(enabled = f.remind, starts = starts)
        }

    /** Total minutes of a week as typed, or null if a day can't be read. */
    fun total(week: List<String>): Int? = week.toWeek()?.values?.sum()

    val parsed: Rules?
        get() {
            val f = shown ?: return null
            val d = data.data ?: return null
            val productive = if (!f.productiveOn) 0 else f.productiveMinutes.trim().toIntOrNull()?.takeIf { it in 1..1440 } ?: return null
            // The work break lives under Work: no work rule, no break.
            val breakMinutes = if (!f.breakOn || !f.workOn) 0 else f.breakMinutes.trim().toIntOrNull()?.takeIf { it in 1..240 } ?: return null
            if (!f.workOn) {
                return d.saved.copy(
                    workMinutes = emptyMap(), workMinutesB = emptyMap(), weekAMonday = null,
                    productiveMinutesPerDay = productive, weeklyReset = f.weeklyReset, breakMinutes = breakMinutes,
                )
            }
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
                breakMinutes = breakMinutes,
            )
        }

    val canSave: Boolean
        get() {
            val rules = parsed ?: return false
            val reminder = parsedReminder ?: return false
            return form != null && (rules != data.data?.saved || reminder != data.data?.reminder)
        }
}

sealed class UnlockRulesEvent {
    data class FormChanged(val form: UnlockRulesForm) : UnlockRulesEvent()
    data object Save : UnlockRulesEvent()
    data object DismissMessage : UnlockRulesEvent()
}

sealed class UnlockRulesNavIntent {
    data object GoBack : UnlockRulesNavIntent()
}

@HiltViewModel
class UnlockRulesViewModel @Inject constructor(
    private val repo: ConfigRepository,
    private val reminder: WorkReminderRepository,
    @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
) : ViewModel() {
    private val form = MutableStateFlow<UnlockRulesForm?>(null)
    private val message = MutableStateFlow<String?>(null)
    private val prefs = context.getSharedPreferences("unlock_rules", android.content.Context.MODE_PRIVATE)
    private val remembered = MutableStateFlow(RememberedWork.decode(prefs.getString("work", null)))

    val state: StateFlow<UnlockRulesScreenState> = combine(repo.rules, reminder.settings, form, message, remembered) { rules, r, f, msg, old ->
        UnlockRulesScreenState(Resource.success(UnlockRulesScreenState.Data(rules, LocalDate.now(), r, old)), f, msg)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UnlockRulesScreenState())

    fun onEvent(event: UnlockRulesEvent) {
        when (event) {
            is UnlockRulesEvent.FormChanged -> form.value = event.form
            UnlockRulesEvent.Save -> {
                val s = state.value
                val rules = s.parsed ?: return
                val schedule = s.parsedReminder ?: return
                val f = s.shown
                // Switching Work off keeps its hours here, so switching it back on brings them back.
                if (f != null && !f.workOn && f.weekA.any { (parseHours(it) ?: 0) > 0 }) {
                    val old = RememberedWork(f.weekA, f.weekB, f.alternating)
                    prefs.edit().putString("work", old.encode()).apply()
                    remembered.value = old
                }
                viewModelScope.launch {
                    if (rules != s.data.data?.saved) repo.save(rules)
                    if (schedule != s.data.data?.reminder) reminder.save(schedule)
                    form.value = null
                    message.value = "Saved"
                }
            }
            UnlockRulesEvent.DismissMessage -> message.value = null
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
    val snackbar = remember { SnackbarHostState() }
    val focus = LocalFocusManager.current
    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        focus.clearFocus()
        snackbar.showSnackbar(msg)
        onEvent(UnlockRulesEvent.DismissMessage)
    }
    Scaffold(
        topBar = { BackTopBar("Unlock rules") { onNavigate(UnlockRulesNavIntent.GoBack) } },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { _ ->
            val form = state.shown ?: return@ScreenResourceNotNull
            val change = { f: UnlockRulesForm -> onEvent(UnlockRulesEvent.FormChanged(f)) }
            val colors = MaterialTheme.colorScheme
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppCard(ScreenPadding) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RuleHeader(Icons.Default.Work, colors.earn, "Work hours", form.workOn) { change(form.withWork(it)) }
                        if (form.workOn) {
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
                            Text("Starts", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            Text(if (form.alternating) "Week A" else "Hours", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            if (form.alternating) Text("Week B", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                        }
                        DayOfWeek.entries.forEachIndexed { i, d ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()), Modifier.width(48.dp))
                                StartField(form.starts[i], Modifier.weight(1f)) { v -> change(form.copy(starts = form.starts.toMutableList().also { it[i] = v })) }
                                HoursField(form.weekA[i], Modifier.weight(1f)) { v -> change(form.copy(weekA = form.weekA.toMutableList().also { it[i] = v })) }
                                if (form.alternating) {
                                    HoursField(form.weekB[i], Modifier.weight(1f)) { v -> change(form.copy(weekB = form.weekB.toMutableList().also { it[i] = v })) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Week", Modifier.width(48.dp), style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.weight(1f))
                            Text(state.total(form.weekA)?.let(::formatHours)?.ifEmpty { "0:00" } ?: "–", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            if (form.alternating) {
                                Text(state.total(form.weekB)?.let(::formatHours)?.ifEmpty { "0:00" } ?: "–", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Ask to start work", Modifier.weight(1f))
                            Switch(checked = form.remind, onCheckedChange = { change(form.copy(remind = it)) })
                        }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        RuleHeader(Icons.Default.Coffee, colors.night, "Work break", form.breakOn) { change(form.copy(breakOn = it)) }
                        if (form.breakOn) OutlinedTextField(
                            value = form.breakMinutes, onValueChange = { change(form.copy(breakMinutes = it)) },
                            label = { Text("Break length (minutes)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        }
                    }
                }
                AppCard(ScreenPadding) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RuleHeader(Icons.Default.Bolt, colors.earn, "Productive time", form.productiveOn) { change(form.copy(productiveOn = it)) }
                        if (form.productiveOn) OutlinedTextField(
                            value = form.productiveMinutes, onValueChange = { change(form.copy(productiveMinutes = it)) },
                            label = { Text("Minutes per day") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                }
                AppCard(ScreenPadding) {
                    CardRow("Reset points on Mondays", null, Icons.Default.EventRepeat, colors.night) {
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

/** A rule's title with its on/off switch; the rule's settings only show while it's on. */
@Composable
private fun RuleHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    title: String,
    on: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconBadge(icon, tint)
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange)
    }
}

@Composable
private fun HoursField(value: String, modifier: Modifier, onChange: (String) -> Unit) {
    // Picked as hours and minutes; values from before (like "6.3") still show and can be re-picked.
    app.timeeconomy.ui.common.TimeField(
        text = value, minutes = parseHours(value), onPick = { onChange(formatHours(it)) }, modifier = modifier,
        placeholder = "0:00", dialogTitle = "Work hours", duration = true, isError = parseHours(value) == null,
    )
}

@Composable
private fun StartField(value: String, modifier: Modifier, onChange: (String) -> Unit) {
    app.timeeconomy.ui.common.TimeField(
        text = value, minutes = parseClockTime(value), onPick = { onChange(formatClockTime(it)) }, modifier = modifier,
        placeholder = "–", dialogTitle = "Work starts",
    )
}
