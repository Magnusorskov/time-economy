package app.timeeconomy.ui.schedules

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.timeeconomy.data.ConfigRepository
import app.timeeconomy.data.WindowEntity
import app.timeeconomy.data.WindowType
import app.timeeconomy.data.newId
import app.timeeconomy.ui.common.BackTopBar
import app.timeeconomy.ui.common.DayPicker
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import app.timeeconomy.ui.common.SectionTitle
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

data class SchedulesForm(
    val id: String? = null,
    val type: WindowType = WindowType.BLACKOUT,
    val start: String = "22:30",
    val end: String = "06:30",
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    val capMinutes: String = "15",
)

/** "22:30" -> 1350, or null when it isn't a valid HH:MM time. */
internal fun parseMinute(text: String): Int? {
    val parts = text.trim().split(":")
    if (parts.size != 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    return if (h in 0..23 && m in 0..59) h * 60 + m else null
}

internal fun formatMinute(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)

data class SchedulesScreenState(
    val data: Resource<Data> = Resource.loading(),
    val form: SchedulesForm? = null,
) {
    data class Data(val blackouts: List<WindowEntity>, val focus: List<WindowEntity>)

    val timeError: String?
        get() = form?.let {
            when {
                parseMinute(it.start) == null || parseMinute(it.end) == null -> "Use 24-hour times like 22:30"
                it.start.trim() == it.end.trim() -> "Start and end can't be the same"
                else -> null
            }
        }
    val daysError: String? get() = form?.let { if (it.days.isEmpty()) "Pick at least one day" else null }
    val capError: String?
        get() = form?.takeIf { it.type == WindowType.FOCUS }?.let {
            val c = it.capMinutes.toIntOrNull()
            if (c == null || c < 0) "Enter the cap in minutes (0 blocks rewards entirely)" else null
        }
    val isFormValid: Boolean get() = form != null && timeError == null && daysError == null && capError == null
}

sealed class SchedulesEvent {
    data class Add(val type: WindowType) : SchedulesEvent()
    data class Edit(val window: WindowEntity) : SchedulesEvent()
    data class FormChanged(val form: SchedulesForm) : SchedulesEvent()
    data object Save : SchedulesEvent()
    data object Delete : SchedulesEvent()
    data object Dismiss : SchedulesEvent()
}

sealed class SchedulesNavIntent {
    data object GoBack : SchedulesNavIntent()
}

@HiltViewModel
class SchedulesViewModel @Inject constructor(private val repo: ConfigRepository) : ViewModel() {
    private val form = MutableStateFlow<SchedulesForm?>(null)

    val state: StateFlow<SchedulesScreenState> = combine(repo.windows, form) { windows, f ->
        SchedulesScreenState(
            Resource.success(
                SchedulesScreenState.Data(
                    blackouts = windows.filter { it.type == WindowType.BLACKOUT },
                    focus = windows.filter { it.type == WindowType.FOCUS },
                ),
            ),
            f,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SchedulesScreenState())

    fun onEvent(event: SchedulesEvent) {
        when (event) {
            is SchedulesEvent.Add -> form.value = if (event.type == WindowType.FOCUS) {
                SchedulesForm(type = WindowType.FOCUS, start = "09:00", end = "16:00", days = DayOfWeek.entries.take(5).toSet())
            } else {
                SchedulesForm()
            }
            is SchedulesEvent.Edit -> form.value = event.window.let { w ->
                SchedulesForm(
                    w.id, w.type, formatMinute(w.startMinute), formatMinute(w.endMinute),
                    w.days.mapNotNull { it.toIntOrNull()?.let(DayOfWeek::of) }.toSet(), w.capMinutes.toString(),
                )
            }
            is SchedulesEvent.FormChanged -> form.value = event.form
            SchedulesEvent.Dismiss -> form.value = null
            SchedulesEvent.Delete -> {
                val id = form.value?.id ?: return
                viewModelScope.launch { repo.deleteWindow(id); form.value = null }
            }
            SchedulesEvent.Save -> {
                if (!state.value.isFormValid) return
                val f = form.value ?: return
                viewModelScope.launch {
                    repo.save(
                        WindowEntity(
                            id = f.id ?: newId(),
                            type = f.type,
                            startMinute = parseMinute(f.start)!!,
                            endMinute = parseMinute(f.end)!!,
                            days = f.days.map { it.value.toString() }.toSet(),
                            capMinutes = if (f.type == WindowType.FOCUS) f.capMinutes.toInt() else 0,
                        ),
                    )
                    form.value = null
                }
            }
        }
    }
}

@Composable
fun SchedulesScreen(viewModel: SchedulesViewModel = hiltViewModel(), onNavigate: (SchedulesNavIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SchedulesScreenContent(state, viewModel::onEvent, onNavigate)
}

private fun describeDays(days: Set<String>): String {
    val parsed = days.mapNotNull { it.toIntOrNull()?.let(DayOfWeek::of) }.sorted()
    return when (parsed.size) {
        7 -> "every day"
        else -> parsed.joinToString { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
    }
}

@Composable
fun SchedulesScreenContent(
    state: SchedulesScreenState,
    onEvent: (SchedulesEvent) -> Unit,
    onNavigate: (SchedulesNavIntent) -> Unit,
) {
    Scaffold(
        topBar = { BackTopBar("Schedules") { onNavigate(SchedulesNavIntent.GoBack) } },
        floatingActionButton = {
            FloatingActionButton(onClick = { onEvent(SchedulesEvent.Add(WindowType.BLACKOUT)) }) {
                Icon(Icons.Default.Add, "Add blackout")
            }
        },
    ) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                item { SectionTitle("Sleep blackouts: no rewards at all") }
                items(data.blackouts, key = { it.id }) { w ->
                    ListItem(
                        modifier = Modifier.clickable { onEvent(SchedulesEvent.Edit(w)) },
                        headlineContent = { Text("${formatMinute(w.startMinute)}–${formatMinute(w.endMinute)}") },
                        supportingContent = { Text("Starts ${describeDays(w.days)}") },
                    )
                }
                item {
                    Row(Modifier.padding(horizontal = 8.dp)) {
                        TextButton(onClick = { onEvent(SchedulesEvent.Add(WindowType.FOCUS)) }) { Text("Add focus window") }
                    }
                }
                item { SectionTitle("Focus windows: cap total reward time") }
                items(data.focus, key = { it.id }) { w ->
                    ListItem(
                        modifier = Modifier.clickable { onEvent(SchedulesEvent.Edit(w)) },
                        headlineContent = { Text("${formatMinute(w.startMinute)}–${formatMinute(w.endMinute)} · max ${w.capMinutes} min") },
                        supportingContent = { Text(describeDays(w.days)) },
                    )
                }
            }
        }
    }
    state.form?.let { WindowDialog(state, it, onEvent) }
}

@Composable
private fun WindowDialog(state: SchedulesScreenState, form: SchedulesForm, onEvent: (SchedulesEvent) -> Unit) {
    val change = { f: SchedulesForm -> onEvent(SchedulesEvent.FormChanged(f)) }
    AlertDialog(
        onDismissRequest = { onEvent(SchedulesEvent.Dismiss) },
        title = { Text(if (form.type == WindowType.BLACKOUT) "Sleep blackout" else "Focus window") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(form.type == WindowType.BLACKOUT, { change(form.copy(type = WindowType.BLACKOUT)) }, { Text("Blackout") })
                    FilterChip(form.type == WindowType.FOCUS, { change(form.copy(type = WindowType.FOCUS)) }, { Text("Focus cap") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(form.start, { change(form.copy(start = it)) }, Modifier.weight(1f), label = { Text("Start") }, singleLine = true)
                    OutlinedTextField(form.end, { change(form.copy(end = it)) }, Modifier.weight(1f), label = { Text("End") }, singleLine = true)
                }
                state.timeError?.let { Text(it) }
                Text("An end before the start runs past midnight. Days are the days it starts.")
                DayPicker(form.days) { d -> change(form.copy(days = if (d in form.days) form.days - d else form.days + d)) }
                state.daysError?.let { Text(it) }
                if (form.type == WindowType.FOCUS) {
                    OutlinedTextField(
                        form.capMinutes, { change(form.copy(capMinutes = it)) },
                        label = { Text("Max reward minutes in this window") }, singleLine = true,
                        isError = state.capError != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        supportingText = { Text(state.capError ?: "Counts daily grants and earned time together") },
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = state.isFormValid, onClick = { onEvent(SchedulesEvent.Save) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (form.id != null) TextButton(onClick = { onEvent(SchedulesEvent.Delete) }) { Text("Delete") }
                TextButton(onClick = { onEvent(SchedulesEvent.Dismiss) }) { Text("Cancel") }
            }
        },
    )
}
