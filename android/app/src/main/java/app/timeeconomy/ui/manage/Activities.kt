package app.timeeconomy.ui.manage

import app.timeeconomy.ui.common.tintFor
import app.timeeconomy.ui.common.iconFor
import app.timeeconomy.ui.common.StylePicker
import app.timeeconomy.parseWholeRate
import app.timeeconomy.core.Style
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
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
    /** Whole points per minute, e.g. "2". */
    val earn: String = "1",
    /** The built-in Work activity: always work, never deleted. */
    val work: Boolean = false,
    val productive: Boolean = true,
    val icon: String? = null,
    val color: Long? = null,
    val position: Int = 0,
)

data class ActivitiesScreenState(
    val data: Resource<Data> = Resource.loading(),
    /** Non-null while the edit dialog is open. */
    val form: ActivitiesForm? = null,
    /** Activity whose long-press menu is open. */
    val menuFor: String? = null,
    /** Activity waiting for "delete?" confirmation. */
    val confirmDelete: Activity? = null,
) {
    data class Data(val activities: List<Activity>)

    val nameError: String? get() = form?.let { if (it.name.isBlank()) "Name is required" else null }
    val rateError: String?
        get() = form?.let { if (parseWholeRate(it.earn) == null) "A whole number from 1 to 100" else null }
    val isFormValid: Boolean get() = form != null && nameError == null && rateError == null
}

sealed class ActivitiesEvent {
    data object Add : ActivitiesEvent()
    data class Edit(val activity: Activity) : ActivitiesEvent()
    data class FormChanged(val form: ActivitiesForm) : ActivitiesEvent()
    data object Save : ActivitiesEvent()
    data object Dismiss : ActivitiesEvent()
    data class OpenMenu(val id: String) : ActivitiesEvent()
    data class Move(val activity: Activity, val by: Int) : ActivitiesEvent()
    data class AskDelete(val activity: Activity) : ActivitiesEvent()
    data object ConfirmDelete : ActivitiesEvent()
}

sealed class ActivitiesNavIntent {
    data object GoBack : ActivitiesNavIntent()
}

@HiltViewModel
class ActivitiesViewModel @Inject constructor(private val repo: ConfigRepository) : ViewModel() {
    private val form = MutableStateFlow<ActivitiesForm?>(null)
    private val menuFor = MutableStateFlow<String?>(null)
    private val confirmDelete = MutableStateFlow<Activity?>(null)

    val state: StateFlow<ActivitiesScreenState> = combine(repo.config, form, menuFor, confirmDelete) { config, f, menu, del ->
        ActivitiesScreenState(
            // Deleted activities are kept (past sessions still count) but not shown.
            data = Resource.success(ActivitiesScreenState.Data(config.activities.filter { !it.archived })),
            form = f,
            menuFor = menu,
            confirmDelete = del,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivitiesScreenState())

    fun onEvent(event: ActivitiesEvent) {
        when (event) {
            ActivitiesEvent.Add -> form.value = ActivitiesForm(position = state.value.data.data?.activities?.size ?: 0)
            is ActivitiesEvent.Edit -> form.value = event.activity.let {
                ActivitiesForm(
                    it.id, it.name, (it.earn.milliPerMinute / 1000).coerceAtLeast(1).toString(), it.work, it.countsProductive,
                    it.style.icon, it.style.color, it.style.position,
                )
            }
            is ActivitiesEvent.FormChanged -> form.update { event.form }
            ActivitiesEvent.Dismiss -> {
                form.value = null
                menuFor.value = null
                confirmDelete.value = null
            }
            ActivitiesEvent.Save -> {
                if (!state.value.isFormValid) return
                val f = form.value ?: return
                viewModelScope.launch {
                    repo.save(
                        Activity(
                            id = f.id ?: newId(),
                            name = f.name.trim(),
                            earn = PointRate(parseWholeRate(f.earn)!!),
                            work = f.work,
                            countsProductive = f.productive,
                            style = Style(f.position, f.icon, f.color),
                        ),
                    )
                    form.value = null
                }
            }
            is ActivitiesEvent.OpenMenu -> menuFor.value = event.id
            is ActivitiesEvent.Move -> {
                menuFor.value = null
                val list = state.value.data.data?.activities ?: return
                val i = list.indexOfFirst { it.id == event.activity.id }
                val j = i + event.by
                if (i < 0 || j !in list.indices) return
                val reordered = list.toMutableList().apply { add(j, removeAt(i)) }
                viewModelScope.launch { repo.reorderActivities(reordered) }
            }
            is ActivitiesEvent.AskDelete -> {
                menuFor.value = null
                form.value = null
                if (!event.activity.work) confirmDelete.value = event.activity
            }
            ActivitiesEvent.ConfirmDelete -> {
                val a = confirmDelete.value ?: return
                confirmDelete.value = null
                viewModelScope.launch { repo.save(a.copy(archived = true)) }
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
                            Box {
                                CardRow(
                                    title = a.name,
                                    subtitle = if (a.work) "Work" else if (a.productive) "Productive" else "Not productive",
                                    icon = iconFor(a.style, a.name, isReward = false, work = a.work),
                                    tint = tintFor(a.style, colors.earn),
                                    onClick = { onEvent(ActivitiesEvent.Edit(a)) },
                                    onLongClick = { onEvent(ActivitiesEvent.OpenMenu(a.id)) },
                                ) { RateChip(a.earn.milliPerMinute, earning = true) }
                                DropdownMenu(expanded = state.menuFor == a.id, onDismissRequest = { onEvent(ActivitiesEvent.Dismiss) }) {
                                    if (i > 0) DropdownMenuItem(text = { Text("Move up") }, onClick = { onEvent(ActivitiesEvent.Move(a, -1)) })
                                    if (i < data.activities.lastIndex) {
                                        DropdownMenuItem(text = { Text("Move down") }, onClick = { onEvent(ActivitiesEvent.Move(a, 1)) })
                                    }
                                    if (!a.work) DropdownMenuItem(text = { Text("Delete") }, onClick = { onEvent(ActivitiesEvent.AskDelete(a)) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    state.form?.let { form -> ActivityDialog(state, form, onEvent) }
    state.confirmDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { onEvent(ActivitiesEvent.Dismiss) },
            title = { Text("Delete ${a.name}?") },
            text = { Text("Points you already earned with it stay.") },
            confirmButton = { TextButton(onClick = { onEvent(ActivitiesEvent.ConfirmDelete) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { onEvent(ActivitiesEvent.Dismiss) }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ActivityDialog(state: ActivitiesScreenState, form: ActivitiesForm, onEvent: (ActivitiesEvent) -> Unit) {
    val change = { f: ActivitiesForm -> onEvent(ActivitiesEvent.FormChanged(f)) }
    AlertDialog(
        onDismissRequest = { onEvent(ActivitiesEvent.Dismiss) },
        title = { Text(if (form.id == null) "New activity" else "Edit activity") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = form.name, onValueChange = { change(form.copy(name = it)) },
                    label = { Text("Name") }, isError = state.nameError != null, singleLine = true,
                )
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = form.earn, onValueChange = { change(form.copy(earn = it)) },
                    label = { Text("Points per minute") }, isError = state.rateError != null, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { state.rateError?.let { Text(it) } },
                )
                if (!form.work) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Productive", Modifier.weight(1f))
                        Switch(checked = form.productive, onCheckedChange = { change(form.copy(productive = it)) })
                    }
                }
                StylePicker(
                    icon = form.icon, color = form.color,
                    defaultIcon = iconForName(form.name, isReward = false, work = form.work),
                    defaultTint = MaterialTheme.colorScheme.earn,
                    onIcon = { change(form.copy(icon = it)) }, onColor = { change(form.copy(color = it)) },
                )
            }
        },
        confirmButton = { TextButton(enabled = state.isFormValid, onClick = { onEvent(ActivitiesEvent.Save) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onEvent(ActivitiesEvent.Dismiss) }) { Text("Cancel") } },
    )
}
