package app.timeeconomy.ui.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import app.timeeconomy.core.Activity
import app.timeeconomy.core.PointRate
import app.timeeconomy.formatRate
import app.timeeconomy.parseRate
import app.timeeconomy.data.ConfigRepository
import app.timeeconomy.data.newId
import app.timeeconomy.ui.common.BackTopBar
import androidx.compose.foundation.layout.PaddingValues
import app.timeeconomy.ui.common.AddFab
import app.timeeconomy.ui.common.AppCard
import app.timeeconomy.ui.common.CardRow
import app.timeeconomy.ui.common.ListHint
import app.timeeconomy.ui.common.RateChip
import app.timeeconomy.ui.common.RowDivider
import app.timeeconomy.ui.common.ScreenPadding
import app.timeeconomy.ui.common.earn
import app.timeeconomy.ui.common.iconForName
import app.timeeconomy.ui.common.Resource
import app.timeeconomy.ui.common.ScreenResourceNotNull
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ActivitiesForm(
    val id: String? = null,
    val name: String = "",
    /** Points per minute, e.g. "1.5". */
    val earn: String = "1",
    val work: Boolean = false,
    val archived: Boolean = false,
)

data class ActivitiesScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Non-null while the edit dialog is open. */
    val form: ActivitiesForm? = null,
) {
    data class Data(val activities: List<Activity>)

    val nameError: String? get() = form?.let { if (it.name.isBlank()) "Name is required" else null }
    val rateError: String?
        get() = form?.let { if (parseRate(it.earn) == null) "Enter points per minute, e.g. 1.5" else null }
    val isFormValid: Boolean get() = form != null && nameError == null && rateError == null
}

sealed class ActivitiesEvent {
    data object Add : ActivitiesEvent()
    data class Edit(val activity: Activity) : ActivitiesEvent()
    data class FormChanged(val form: ActivitiesForm) : ActivitiesEvent()
    data object Save : ActivitiesEvent()
    data object Dismiss : ActivitiesEvent()
}

sealed class ActivitiesNavIntent {
    data object GoBack : ActivitiesNavIntent()
}

@HiltViewModel
class ActivitiesViewModel @Inject constructor(private val repo: ConfigRepository) : ViewModel() {
    private val form = MutableStateFlow<ActivitiesForm?>(null)

    val state: StateFlow<ActivitiesScreenState> = combine(repo.config, form) { config, f ->
        ActivitiesScreenState(
            data = Resource.success(ActivitiesScreenState.Data(config.activities.sortedBy { it.archived })),
            form = f,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivitiesScreenState())

    fun onEvent(event: ActivitiesEvent) {
        when (event) {
            ActivitiesEvent.Add -> form.value = ActivitiesForm()
            is ActivitiesEvent.Edit -> form.value = event.activity.let {
                ActivitiesForm(it.id, it.name, formatRate(it.earn.milliPerMinute), it.work, it.archived)
            }
            is ActivitiesEvent.FormChanged -> form.update { event.form }
            ActivitiesEvent.Dismiss -> form.value = null
            ActivitiesEvent.Save -> {
                if (!state.value.isFormValid) return
                val f = form.value ?: return
                viewModelScope.launch {
                    repo.save(
                        Activity(
                            id = f.id ?: newId(),
                            name = f.name.trim(),
                            earn = PointRate(parseRate(f.earn)!!),
                            work = f.work,
                            archived = f.archived,
                        ),
                    )
                    form.value = null
                }
            }
        }
    }
}

@Composable
fun ActivitiesScreen(
    viewModel: ActivitiesViewModel = hiltViewModel(),
    onNavigate: (ActivitiesNavIntent) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ActivitiesScreenContent(state, viewModel::onEvent, onNavigate)
}

@Composable
fun ActivitiesScreenContent(
    state: ActivitiesScreenState,
    onEvent: (ActivitiesEvent) -> Unit,
    onNavigate: (ActivitiesNavIntent) -> Unit,
) {
    Scaffold(
        topBar = { BackTopBar("Activities") { onNavigate(ActivitiesNavIntent.GoBack) } },
        floatingActionButton = {
            AddFab("Add activity") { onEvent(ActivitiesEvent.Add) }
        },
    ) { padding ->
        ScreenResourceNotNull(state.data, Modifier.padding(padding)) { data ->
            val colors = MaterialTheme.colorScheme
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
                item {
                    AppCard(ScreenPadding) {
                        data.activities.forEachIndexed { i, a ->
                            if (i > 0) RowDivider()
                            CardRow(
                                title = if (a.archived) "${a.name} (archived)" else a.name,
                                subtitle = if (a.work) "Work" else if (a.productive) "Productive" else "Earns nothing",
                                icon = iconForName(a.name, isReward = false, work = a.work),
                                tint = colors.earn,
                                enabled = !a.archived,
                                onClick = { onEvent(ActivitiesEvent.Edit(a)) },
                            ) { RateChip(a.earn.milliPerMinute, earning = true) }
                        }
                    }
                }
                item { ListHint("Work activities count toward the daily work target. Anything else that earns points counts as productive time.") }
            }
        }
    }
    state.form?.let { form -> ActivityDialog(state, form, onEvent) }
}

@Composable
private fun ActivityDialog(state: ActivitiesScreenState, form: ActivitiesForm, onEvent: (ActivitiesEvent) -> Unit) {
    val change = { f: ActivitiesForm -> onEvent(ActivitiesEvent.FormChanged(f)) }
    AlertDialog(
        onDismissRequest = { onEvent(ActivitiesEvent.Dismiss) },
        title = { Text(if (form.id == null) "New activity" else "Edit activity") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = form.name, onValueChange = { change(form.copy(name = it)) },
                    label = { Text("Name") }, isError = state.nameError != null, singleLine = true,
                )
                OutlinedTextField(
                    value = form.earn, onValueChange = { change(form.copy(earn = it)) },
                    label = { Text("Points per minute") }, isError = state.rateError != null, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                state.rateError?.let { Text(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Work")
                        Text(
                            if (form.work) "Counts toward the daily work target" else "Counts as productive time if it earns points",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(checked = form.work, onCheckedChange = { change(form.copy(work = it)) })
                }
                if (form.id != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Archived", Modifier.weight(1f))
                        Switch(checked = form.archived, onCheckedChange = { change(form.copy(archived = it)) })
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = state.isFormValid, onClick = { onEvent(ActivitiesEvent.Save) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onEvent(ActivitiesEvent.Dismiss) }) { Text("Cancel") } },
    )
}
